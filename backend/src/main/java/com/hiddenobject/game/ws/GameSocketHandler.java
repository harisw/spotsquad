package com.hiddenobject.game.ws;

import com.hiddenobject.game.application.GameService;
import com.hiddenobject.game.domain.*;
import com.hiddenobject.game.ws.protocol.ClientMessage;
import com.hiddenobject.game.ws.protocol.ProtocolMapper;
import com.hiddenobject.game.ws.protocol.ServerMessage;
import com.hiddenobject.game.ws.protocol.ServerMessage.ErrorCode;
import com.hiddenobject.session.SessionPlayer;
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
import java.time.LocalDate;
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
        SessionPlayer me = SessionPlayer.from(attrs).orElseThrow(); // a bug if missing: the handshake checked it
        Player player = new Player(me.id(), me.nickname());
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
            sendError(connection, ErrorCode.BAD_MESSAGE);
            return;
        }

        String name = switch (command) {
            case ClientMessage.Start _ -> "start";
            case ClientMessage.StartDaily _ -> "start_daily";
            case ClientMessage.Click _ -> "click";
            case ClientMessage.GiveUp _ -> "give_up";
        };
        try {
            // Spring traces HTTP requests by itself, but not frames on a raw WebSocket: one span per command.
            Observation.createNotStarted("game.command", observations)
                    .contextualName("game " + name)                             // the span's name in the trace view
                    .lowCardinalityKeyValue("command", name)                    // metric tag: four possible values
                    .highCardinalityKeyValue("room", connection.room().code()) // trace only: unbounded values
                    .observe(() -> {
                        switch (command) {
                            case ClientMessage.Start(int difficulty, GameMode mode) -> start(connection, difficulty, mode);
                            case ClientMessage.StartDaily(LocalDate date, GameMode mode) ->
                                    start(connection, new LevelChoice.Daily(date), mode);
                            case ClientMessage.Click(double x, double y) -> click(connection, x, y);
                            case ClientMessage.GiveUp() -> giveUp(connection);
                        }
                    });
        } catch (RuntimeException e) { // observe() records the error on the span and rethrows; the database may be down
            log.error("Failed to handle {} from player {}", command, connection.player().id(), e);
            sendError(connection, ErrorCode.SERVER_ERROR);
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

    private void start(RoomConnections.Connection c, int difficultyNumber, GameMode chosenMode) {
        Difficulty difficulty;
        try {
            difficulty = new Difficulty(difficultyNumber);
        } catch (IllegalArgumentException e) {
            sendError(c, ErrorCode.BAD_MESSAGE);
            return;
        }

        start(c, new LevelChoice.Random(difficulty), chosenMode);
    }

    private void start(RoomConnections.Connection c, LevelChoice choice, GameMode chosenMode) {
        switch (game.start(c.room(), c.player().id(), choice, chosenMode)) {
            case StartResult.Started(Level level, GameMode mode) -> connections.broadcast(c.room(),
                    new ServerMessage.RoundStarted(ProtocolMapper.round(level, mode, mode.timeLimit().orElse(null))));
            case StartResult.NotHost() -> sendError(c, ErrorCode.NOT_HOST);
            case StartResult.AlreadyPlaying() -> sendError(c, ErrorCode.ALREADY_PLAYING);
            case StartResult.NoLevel() -> sendError(c, ErrorCode.NO_LEVEL);
            case StartResult.NoDaily() -> sendError(c, ErrorCode.NO_DAILY);
        }
    }

    private void giveUp(RoomConnections.Connection c) {
        switch (game.giveUp(c.room(), c.player().id())) {
            case GiveUpResult.Ended(RoundResult result) ->
                    connections.broadcast(c.room(), new ServerMessage.RoundOver(ProtocolMapper.result(result)));
            case GiveUpResult.NotHost() -> sendError(c, ErrorCode.NOT_HOST);
            case GiveUpResult.NotPlaying() -> { } // it ended a moment ago: that news is already on its way
        }
    }

    private void click(RoomConnections.Connection c, double x, double y) {
        Point point;
        try {
            point = new Point(x, y);
        } catch (IllegalArgumentException e) {
            sendError(c, ErrorCode.BAD_CLICK);
            return;
        }

        switch (game.click(c.room(), c.player().id(), point)) {
            case ClickOutcome.Found(HiddenObject object, String by) ->
                    connections.broadcast(c.room(), new ServerMessage.Found(ProtocolMapper.found(object, by)));
            case ClickOutcome.RoundOver(HiddenObject last, String by, RoundResult result) -> {
                connections.broadcast(c.room(), new ServerMessage.Found(ProtocolMapper.found(last, by)));
                connections.broadcast(c.room(), new ServerMessage.RoundOver(ProtocolMapper.result(result)));
            }
            case ClickOutcome.Miss(Point p, Duration cooldown) ->
                    connections.send(c, new ServerMessage.Miss(p.x(), p.y(), cooldown.toMillis()));
            case ClickOutcome.CoolingDown _ -> sendError(c, ErrorCode.COOLING_DOWN);
            case ClickOutcome.AlreadyFound _, ClickOutcome.NotPlaying _ -> { } // nothing to tell anyone
        }
    }

    private void sendError(RoomConnections.Connection c, ErrorCode code) {
        connections.send(c, new ServerMessage.ErrorMessage(code));
    }

    private void reject(WebSocketSession session, CloseStatus status) throws IOException {
        connections.unregister(session.getId());
        session.close(status);
    }
}
