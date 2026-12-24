package com.hiddenobject.game.ws;

import com.hiddenobject.game.domain.Player;
import com.hiddenobject.game.ws.protocol.ServerMessage;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.SessionLimitExceededException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** This replica's sockets. A broadcast goes through Redis, so it reaches the other replicas' sockets too (ADR-16). */
@Component
class RoomConnections {
    static final String CHANNEL = "spotsquad:room-events";
    private static final Logger log = LoggerFactory.getLogger(RoomConnections.class);
    private static final int SEND_TIME_LIMIT_MS = 5_000;
    private static final int BUFFER_LIMIT_BYTES = 64 * 1024;
    private static final long PING_EVERY_MS = 5_000; // the browser gives up after 15 s of silence

    record Connection(String sessionId, WebSocketSession out, String roomCode, Player player,
                      EventsBeforeSnapshot eventsBeforeSnapshot) {}

    /** The browser ignores events until it has a snapshot, so they wait here until it is sent. */
    static final class EventsBeforeSnapshot {
        private final List<String> waiting = new ArrayList<>();
        private boolean snapshotSent;

        synchronized boolean hold(String event) {
            if (snapshotSent) return false;
            return waiting.add(event);
        }

        synchronized void release(Consumer<String> send) {
            waiting.forEach(send);
            waiting.clear();
            snapshotSent = true;
        }
    }

    private final JsonMapper json;
    private final ObservationRegistry observations;
    private final StringRedisTemplate redis;
    private final String replicaId;
    private final Map<String, Connection> bySession = new ConcurrentHashMap<>();
    private final Map<String, Set<Connection>> byRoom = new ConcurrentHashMap<>();

    RoomConnections(JsonMapper json, ObservationRegistry observations, StringRedisTemplate redis) {
        this.json = json;
        this.observations = observations;
        this.redis = redis;
        String podName = System.getenv("HOSTNAME");
        this.replicaId = podName != null && !podName.isBlank() ? podName : UUID.randomUUID().toString();
    }

    String replicaId() {
        return replicaId;
    }

    /** Where a replica records its sockets, so another replica can clean up after it if it dies. */
    static String socketsKey(String replicaId) {
        return "spotsquad:replica:" + replicaId + ":sockets";
    }

    Connection register(WebSocketSession session, String roomCode, Player player) {
        var out = new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, BUFFER_LIMIT_BYTES);
        Connection connection = new Connection(session.getId(), out, roomCode, player, new EventsBeforeSnapshot());
        redis.opsForHash().put(socketsKey(replicaId), connection.sessionId(), roomCode + "|" + player.id());
        bySession.put(connection.sessionId(), connection);
        // Not computeIfAbsent(...).add(...): another thread could remove the empty set between the two calls.
        byRoom.compute(roomCode, (code, set) -> {
            Set<Connection> members = set != null ? set : ConcurrentHashMap.newKeySet();
            members.add(connection);
            return members;
        });
        return connection;
    }

    Optional<Connection> find(String sessionId) {
        return Optional.ofNullable(bySession.get(sessionId));
    }

    List<Connection> all() {
        return List.copyOf(bySession.values());
    }

    /** Empty if nobody has to leave for this socket (any more). */
    Optional<Connection> unregister(String sessionId) {
        Connection connection = bySession.remove(sessionId);
        if (connection == null) return Optional.empty();
        byRoom.computeIfPresent(connection.roomCode(), (code, set) -> {
            set.remove(connection);
            return set.isEmpty() ? null : set; // null removes the room
        });
        boolean anotherReplicaLeftForIt = redis.opsForHash().delete(socketsKey(replicaId), sessionId) == 0;
        return anotherReplicaLeftForIt ? Optional.empty() : Optional.of(connection);
    }

    void send(Connection connection, ServerMessage message) {
        sendRaw(connection, serialize(message));
    }

    void sendSnapshot(Connection connection, ServerMessage.Snapshot snapshot) {
        send(connection, snapshot);
        connection.eventsBeforeSnapshot().release(event -> sendRaw(connection, event));
    }

    void broadcast(String roomCode, ServerMessage message) {
        String type = message.getClass().getSimpleName();
        Observation.createNotStarted("game.broadcast", observations)
                .contextualName("broadcast " + type)
                .lowCardinalityKeyValue("message", type)
                .observe(() -> redis.convertAndSend(CHANNEL, roomCode + "\n" + serialize(message)));
    }

    /** @param event the room's code, a line break, and the message */
    void deliver(String event) {
        int newline = event.indexOf('\n');
        if (newline < 0) return;
        String payload = event.substring(newline + 1);
        for (Connection connection : byRoom.getOrDefault(event.substring(0, newline), Set.of())) {
            boolean held = connection.eventsBeforeSnapshot().hold(payload);
            if (!held) sendRaw(connection, payload);
        }
    }

    @Scheduled(initialDelay = PING_EVERY_MS, fixedDelay = PING_EVERY_MS)
    void ping() {
        String ping = serialize(new ServerMessage.Ping());
        for (Connection connection : bySession.values()) sendRaw(connection, ping);
    }

    private String serialize(ServerMessage message) {
        return json.writerFor(ServerMessage.class).writeValueAsString(message);
    }

    private void sendRaw(Connection connection, String payload) {
        try {
            connection.out().sendMessage(new TextMessage(payload));
        } catch (SessionLimitExceededException tooSlow) {
            // Closing a stuck socket can take a while, and the other players' messages must not wait for it.
            Thread.startVirtualThread(() -> close(connection, tooSlow.getStatus()));
        } catch (IOException | RuntimeException e) {
            log.debug("Dropping a message for {}: {}", connection.player().id(), e.getMessage());
        }
    }

    void close(Connection connection, CloseStatus status) {
        try {
            connection.out().close(status);
        } catch (IOException e) {
            log.debug("Socket of {} was already closed", connection.player().id());
        }
    }
}
