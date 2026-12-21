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
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The sockets this replica holds, and the way a broadcast reaches every replica's sockets (ADR-16). A broadcast
 * is published on one Redis channel; every replica, this one included, receives it in {@link #deliver} and sends
 * it to its own sockets in that room. A message for one player goes straight to the socket instead.
 */
@Component
class RoomConnections {
    static final String CHANNEL = "spotsquad:room-events";
    private static final Logger log = LoggerFactory.getLogger(RoomConnections.class);
    private static final int SEND_TIME_LIMIT_MS = 5_000;
    private static final int BUFFER_LIMIT_BYTES = 64 * 1024;

    record Connection(String sessionId, WebSocketSession out, String roomCode, Player player) {}

    private final JsonMapper json;
    private static final long PING_EVERY_MS = 5_000; // the browser gives up on a server that is silent for 15 s

    private final ObservationRegistry observations;
    private final StringRedisTemplate redis;
    private final String replicaId;
    private final Map<String, Connection> bySession = new ConcurrentHashMap<>();
    private final Map<String, Set<Connection>> byRoom = new ConcurrentHashMap<>();

    RoomConnections(JsonMapper json, ObservationRegistry observations, StringRedisTemplate redis) {
        this.json = json;
        this.observations = observations;
        this.redis = redis;
        // The pod's name in Kubernetes. Anything unique will do elsewhere.
        String hostname = System.getenv("HOSTNAME");
        this.replicaId = hostname != null && !hostname.isBlank() ? hostname : UUID.randomUUID().toString();
    }

    String replicaId() {
        return replicaId;
    }

    /** Where a replica records its sockets, so another replica can clean up after it if it dies. */
    static String socketsKey(String replicaId) {
        return "spotsquad:replica:" + replicaId + ":sockets";
    }

    Connection register(WebSocketSession session, String roomCode, Player player) {
        // Decorator: same interface, plus thread-safe sending with a time and buffer limit.
        var out = new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, BUFFER_LIMIT_BYTES);
        Connection connection = new Connection(session.getId(), out, roomCode, player);
        bySession.put(connection.sessionId(), connection);
        // compute() is atomic per key. computeIfAbsent(...).add(...) is NOT: another thread could
        // remove the empty set between the two calls, and this player would never get a broadcast.
        byRoom.compute(roomCode, (code, set) -> {
            Set<Connection> members = set != null ? set : ConcurrentHashMap.newKeySet();
            members.add(connection);
            return members;
        });
        redis.opsForHash().put(socketsKey(replicaId), connection.sessionId(), roomCode + "|" + player.id());
        return connection;
    }

    Optional<Connection> find(String sessionId) {
        return Optional.ofNullable(bySession.get(sessionId));
    }

    List<Connection> all() {
        return List.copyOf(bySession.values());
    }

    Optional<Connection> unregister(String sessionId) {
        Connection connection = bySession.remove(sessionId);
        if (connection == null) return Optional.empty();
        byRoom.computeIfPresent(connection.roomCode(), (code, set) -> {
            set.remove(connection);
            return set.isEmpty() ? null : set; // returning null removes the key: the map doesn't grow forever
        });
        redis.opsForHash().delete(socketsKey(replicaId), sessionId);
        return Optional.of(connection);
    }

    void send(Connection connection, ServerMessage message) {
        sendRaw(connection, serialize(message));
    }

    /** Observer: every connection in the room, on every replica, is notified. Serialized once, here. */
    void broadcast(String roomCode, ServerMessage message) {
        String type = message.getClass().getSimpleName();
        Observation.createNotStarted("game.broadcast", observations)
                .contextualName("broadcast " + type)
                .lowCardinalityKeyValue("message", type)
                .observe(() -> redis.convertAndSend(CHANNEL, roomCode + "\n" + serialize(message)));
    }

    /** A broadcast from the channel: the room's code, a line break, and the message as it goes on the wire. */
    void deliver(String event) {
        int newline = event.indexOf('\n');
        if (newline < 0) return;
        String payload = event.substring(newline + 1);
        byRoom.getOrDefault(event.substring(0, newline), Set.of())
                .forEach(connection -> sendRaw(connection, payload));
    }

    /** Only to this replica's own sockets: a ping says that this server is alive, so it never crosses pub/sub. */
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
        } catch (IOException | RuntimeException e) { // closed socket, or the buffer limit was hit
            log.debug("Dropping a message for {}: {}", connection.player().id(), e.getMessage());
        }
    }
}
