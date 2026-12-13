package com.hiddenobject.game.ws;

import com.hiddenobject.game.domain.Player;
import com.hiddenobject.game.domain.Room;
import com.hiddenobject.game.ws.protocol.ServerMessage;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class RoomConnections {
    private static final Logger log = LoggerFactory.getLogger(RoomConnections.class);
    private static final int SEND_TIME_LIMIT_MS = 5_000;
    private static final int BUFFER_LIMIT_BYTES = 64 * 1024;

    record Connection(String sessionId, WebSocketSession out, Room room, Player player) {}

    private final JsonMapper json;
    private final ObservationRegistry observations;
    private final Map<String, Connection> bySession = new ConcurrentHashMap<>();
    private final Map<String, Set<Connection>> byRoom = new ConcurrentHashMap<>();

    RoomConnections(JsonMapper json, ObservationRegistry observations) {
        this.json = json;
        this.observations = observations;
    }

    Connection register(WebSocketSession session, Room room, Player player) {
        // Decorator: same interface, plus thread-safe sending with a time and buffer limit.
        var out = new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, BUFFER_LIMIT_BYTES);
        Connection connection = new Connection(session.getId(), out, room, player);
        bySession.put(connection.sessionId(), connection);
        // compute() is atomic per key. computeIfAbsent(...).add(...) is NOT: another thread could
        // remove the empty set between the two calls, and this player would never get a broadcast.
        byRoom.compute(room.code(), (code, set) -> {
            Set<Connection> members = set != null ? set : ConcurrentHashMap.newKeySet();
            members.add(connection);
            return members;
        });
        return connection;
    }

    Optional<Connection> find(String sessionId) {
        return Optional.ofNullable(bySession.get(sessionId));
    }

    Optional<Connection> unregister(String sessionId) {
        Connection connection = bySession.remove(sessionId);
        if (connection == null) return Optional.empty();
        byRoom.computeIfPresent(connection.room().code(), (code, set) -> {
            set.remove(connection);
            return set.isEmpty() ? null : set; // returning null removes the key: the map doesn't grow forever
        });
        return Optional.of(connection);
    }

    void send(Connection connection, ServerMessage message) {
        sendRaw(connection, serialize(message));
    }

    /** Observer: every connection in the room is notified. Serialized once, sent to each. */
    void broadcast(Room room, ServerMessage message) {
        Set<Connection> targets = byRoom.getOrDefault(room.code(), Set.of());
        String type = message.getClass().getSimpleName();
        Observation.createNotStarted("game.broadcast", observations)
                .contextualName("broadcast " + type)
                .lowCardinalityKeyValue("message", type)
                .highCardinalityKeyValue("recipients", String.valueOf(targets.size()))
                .observe(() -> {
                    String payload = serialize(message);
                    targets.forEach(connection -> sendRaw(connection, payload));
                });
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
