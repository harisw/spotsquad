package com.hiddenobject.game.ws;

import com.hiddenobject.game.GameProperties;
import com.hiddenobject.game.domain.*;
import com.hiddenobject.game.application.LevelCatalog;
import com.hiddenobject.game.application.RoomRegistry;
import com.hiddenobject.game.ws.protocol.ClientMessage;
import com.hiddenobject.game.ws.protocol.ProtocolMapper;
import com.hiddenobject.game.ws.protocol.ServerMessage;
import com.hiddenobject.session.SessionKeys;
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

/** Transport only: turns WebSocket frames into room calls, and room results into messages. */
@Component
class GameSocketHandler extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(GameSocketHandler.class);

    private final RoomRegistry rooms;
    private final LevelCatalog levels;
    private final RoomConnections connections;
    private final JsonMapper json;
    private final GameProperties properties;

    GameSocketHandler(RoomRegistry rooms, LevelCatalog levels, RoomConnections connections,
                      JsonMapper json, GameProperties properties) {
        this.rooms = rooms;
        this.levels = levels;
        this.connections = connections;
        this.json = json;
        this.properties = properties;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        Map<String, Object> attrs = session.getAttributes();
        Player player = new Player((String) attrs.get(SessionKeys.PLAYER_ID), (String) attrs.get(SessionKeys.NICKNAME));
        Optional<Room> maybeRoom = rooms.find((String) attrs.get(GameHandshakeInterceptor.ROOM_CODE));
        if (maybeRoom.isEmpty()) {
            session.close(new CloseStatus(4404, "Room not found"));
            return;
        }
        Room room = maybeRoom.get();
        var connection = connections.register(session, room, player); // register before joining, so no event slips past us

        switch (room.join(player)) {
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

        try {
            switch (command) {
                case ClientMessage.Start() -> start(connection);
                case ClientMessage.Click(double x, double y) -> click(connection, x, y);
            }
        } catch (RuntimeException e) { // e.g. the database is down: tell this player, keep the socket open
            log.error("Failed to handle {} from player {}", command, connection.player().id(), e);
            connections.send(connection, new ServerMessage.ErrorMessage("server_error"));
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        connections.unregister(session.getId()).ifPresent(connection -> { // empty if it was rejected before joining
            Room room = connection.room();
            DisconnectResult result = room.disconnect(connection.player().id());
            if (result.wentOffline()) {
                connections.broadcast(room, new ServerMessage.PlayerLeft(connection.player().id(), result.hostId()));
            }
        });
    }

    private void start(RoomConnections.Connection c) {
        if (!c.room().isHost(c.player().id())) { // cheap check first: non-hosts cause no database work
            connections.send(c, new ServerMessage.ErrorMessage("not_host"));
            return;
        }
        Level level = levels.randomLevel(properties.defaultLocale()); // database I/O, outside the room's lock
        switch (c.room().start(c.player().id(), level)) {            // re-checked atomically under the lock
            case StartResult.Started(Level started) ->
                    connections.broadcast(c.room(), new ServerMessage.RoundStarted(ProtocolMapper.level(started)));
            case StartResult.NotHost() -> connections.send(c, new ServerMessage.ErrorMessage("not_host")); // host left meanwhile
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

        switch (c.room().click(c.player().id(), point)) {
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