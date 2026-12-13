package com.hiddenobject.game.ws;

import com.hiddenobject.game.application.GameService;
import com.hiddenobject.game.domain.*;
import com.hiddenobject.game.ws.protocol.ClientMessage;
import com.hiddenobject.game.ws.protocol.ProtocolMapper;
import com.hiddenobject.game.ws.protocol.ServerMessage;
import com.hiddenobject.session.SessionKeys;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/** Transport only: parses frames, calls GameService, and sends the results as messages. */
@Component
class GameSocketHandler extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(GameSocketHandler.class);

    private final GameService game;
    private final RoomConnections connections;
    private final JsonMapper json;
    private final ObservationRegistry observations;

    GameSocketHandler(GameService game, RoomConnections connections, JsonMapper json,
                      ObservationRegistry observations) {
        this.game = game;
        this.connections = connections;
        this.json = json;
        this.observations = observations;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        Map<String, Object> attrs = session.getAttributes();
        Player player = new Player((String) attrs.get(SessionKeys.PLAYER_ID), (String) attrs.get(SessionKeys.NICKNAME));
        Optional<Room> maybeRoom = game.findRoom((String) attrs.get(GameHandshakeInterceptor.ROOM_CODE));
        if (maybeRoom.isEmpty()) {
            session.close(new CloseStatus(4404, "Room not found"));
            return;
        }
        Room room = maybeRoom.get();
        var connection = connections.register(session, room, player); // register before joining, so no event slips past us

        switch (game.join(room, player)) {
            case JoinResult.Joined(boolean firstConnection, RoomView view) -> {
                connections.send(connection, ProtocolMapper.snapshot(view, player.id()));
                if (firstConnection) {
                    connections.broadcast(room, new ServerMessage.PlayerJoined(
                            new ServerMessage.PlayerDto(player.id(), player.nickname(), true)));
                }
            }
            case JoinResult.Full() -> reject(session, new CloseStatus(4409, "Room is full"));
            case JoinResult.Closed() -> reject(session, new CloseStatus(4410, "Room is closed"));
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        var connection = connections.find(session.getId()).orElse(null);
        if (connection == null) return;

        ClientMessage command;
        try {
            command = json.readValue(message.getPayload(), ClientMessage.class);
        } catch (JacksonException e) { // unchecked in Jackson 3
            connections.send(connection, new ServerMessage.ErrorMessage("bad_message"));
            return;
        }

        String name = switch (command) {
            case ClientMessage.Start _ -> "start";
            case ClientMessage.Click _ -> "click";
        };
        try {
            // Spring traces HTTP requests by itself, but not frames on a raw WebSocket: one span per command.
            Observation.createNotStarted("game.command", observations)
                    .contextualName("game " + name)                             // the span's name in the trace view
                    .lowCardinalityKeyValue("command", name)                    // metric tag: two possible values
                    .highCardinalityKeyValue("room", connection.room().code()) // trace only: unbounded values
                    .observe(() -> {
                        switch (command) {
                            case ClientMessage.Start() -> start(connection);
                            case ClientMessage.Click(double x, double y) -> click(connection, x, y);
                        }
                    });
        } catch (RuntimeException e) { // observe() records the error on the span and rethrows; the database may be down
            log.error("Failed to handle {} from player {}", command, connection.player().id(), e);
            connections.send(connection, new ServerMessage.ErrorMessage("server_error"));
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        connections.unregister(session.getId()).ifPresent(connection -> { // empty if it was rejected before joining
            Room room = connection.room();
            DisconnectResult result = game.leave(room, connection.player().id());
            if (result.wentOffline()) {
                connections.broadcast(room, new ServerMessage.PlayerLeft(connection.player().id(), result.hostId()));
            }
        });
    }

    private void start(RoomConnections.Connection c) {
        switch (game.start(c.room(), c.player().id())) {
            case StartResult.Started(Level started) ->
                    connections.broadcast(c.room(), new ServerMessage.RoundStarted(ProtocolMapper.level(started)));
            case StartResult.NotHost() -> connections.send(c, new ServerMessage.ErrorMessage("not_host"));
            case StartResult.AlreadyPlaying() -> connections.send(c, new ServerMessage.ErrorMessage("already_playing"));
        }
    }

    private void click(RoomConnections.Connection c, double x, double y) {
        Point point;
        try {
            point = new Point(x, y);
        } catch (IllegalArgumentException e) {
            connections.send(c, new ServerMessage.ErrorMessage("bad_click"));
            return;
        }

        switch (game.click(c.room(), c.player().id(), point)) {
            case ClickOutcome.Found(HiddenObject object, String by) ->
                    connections.broadcast(c.room(), new ServerMessage.Found(ProtocolMapper.found(object, by)));
            case ClickOutcome.RoundOver(HiddenObject last, String by, Duration elapsed, Map<String, Integer> counts) -> {
                connections.broadcast(c.room(), new ServerMessage.Found(ProtocolMapper.found(last, by)));
                connections.broadcast(c.room(), new ServerMessage.RoundOver(elapsed.toMillis(), counts));
            }
            case ClickOutcome.Miss(Point p, Duration cooldown) ->
                    connections.send(c, new ServerMessage.Miss(p.x(), p.y(), cooldown.toMillis()));
            case ClickOutcome.CoolingDown _ -> connections.send(c, new ServerMessage.ErrorMessage("cooling_down"));
            case ClickOutcome.AlreadyFound _, ClickOutcome.NotPlaying _ -> { } // nothing to tell anyone
        }
    }

    private void reject(WebSocketSession session, CloseStatus status) throws IOException {
        connections.unregister(session.getId());
        session.close(status);
    }
}
