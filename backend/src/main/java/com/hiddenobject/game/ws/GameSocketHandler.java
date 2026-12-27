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
        Map<String, Object> attributes = session.getAttributes();
        SessionPlayer sessionPlayer = SessionPlayer.from(attributes).orElseThrow();
        Player player = new Player(sessionPlayer.id(), sessionPlayer.nickname());
        String code = (String) attributes.get(GameHandshakeInterceptor.ROOM_CODE);
        var connection = connections.register(session, code, player); // before joining, so no event is missed

        Optional<JoinResult> joined;
        try {
            joined = game.join(code, player);
        } catch (RuntimeException e) {
            connections.unregister(session.getId()); // or closing the socket would leave a room it never joined
            throw e;
        }
        if (joined.isEmpty()) {
            reject(session, new CloseStatus(4404, "Room not found"));
            return;
        }
        switch (joined.get()) {
            case JoinResult.Joined(boolean firstConnection, RoomView view) -> {
                connections.sendSnapshot(connection, ProtocolMapper.toSnapshot(view, player.id()));
                if (firstConnection) {
                    connections.broadcast(code, new ServerMessage.PlayerJoined(
                            new ServerMessage.PlayerDto(player.id(), player.nickname(), true), view.hostId()));
                }
            }
            case JoinResult.Full() -> reject(session, new CloseStatus(4409, "Room is full"));
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        var connection = connections.find(session.getId()).orElse(null);
        if (connection == null) return;

        ClientMessage command;
        try {
            command = json.readValue(message.getPayload(), ClientMessage.class);
        } catch (JacksonException e) {
            sendError(connection, ErrorCode.BAD_MESSAGE);
            return;
        }

        if (command == null) return; // the frame said "null"

        String name = switch (command) {
            case ClientMessage.Start _ -> "start";
            case ClientMessage.StartDaily _ -> "start_daily";
            case ClientMessage.Click _ -> "click";
            case ClientMessage.Hint _ -> "hint";
            case ClientMessage.GiveUp _ -> "give_up";
        };
        try {
            Observation.createNotStarted("game.command", observations)
                    .contextualName("game " + name)
                    .lowCardinalityKeyValue("command", name)
                    .highCardinalityKeyValue("room", connection.roomCode())
                    .observe(() -> {
                        switch (command) {
                            case ClientMessage.Start(int difficulty, GameMode mode) -> startRandom(connection, difficulty, mode);
                            case ClientMessage.StartDaily(LocalDate date, GameMode mode) ->
                                    startRound(connection, new LevelChoice.Daily(date), mode);
                            case ClientMessage.Click(double x, double y) -> click(connection, x, y);
                            case ClientMessage.Hint() -> hint(connection);
                            case ClientMessage.GiveUp() -> giveUp(connection);
                        }
                    });
        } catch (RuntimeException e) {
            log.error("Failed to handle {} from player {}", command, connection.player().id(), e);
            sendError(connection, ErrorCode.SERVER_ERROR);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        connections.unregister(session.getId())
                .ifPresent(connection -> leave(connection.roomCode(), connection.player().id()));
    }

    void leave(String roomCode, String playerId) {
        game.leave(roomCode, playerId)
                .filter(DisconnectResult::wentOffline)
                .ifPresent(result -> connections.broadcast(roomCode, new ServerMessage.PlayerLeft(playerId, result.hostId())));
    }

    private void startRandom(RoomConnections.Connection connection, int difficultyNumber, GameMode chosenMode) {
        Difficulty difficulty;
        try {
            difficulty = new Difficulty(difficultyNumber);
        } catch (IllegalArgumentException e) {
            sendError(connection, ErrorCode.BAD_MESSAGE);
            return;
        }

        startRound(connection, new LevelChoice.Random(difficulty), chosenMode);
    }

    private void startRound(RoomConnections.Connection connection, LevelChoice choice, GameMode chosenMode) {
        Optional<StartResult> started = game.start(connection.roomCode(), connection.player().id(), choice, chosenMode);
        if (started.isEmpty()) return;
        switch (started.get()) {
            case StartResult.Started(Level level, GameMode mode) -> connections.broadcast(connection.roomCode(),
                    new ServerMessage.RoundStarted(ProtocolMapper.toRound(level, mode, mode.timeLimit().orElse(null), Room.HINTS_PER_LEVEL)));
            case StartResult.NotHost() -> sendError(connection, ErrorCode.NOT_HOST);
            case StartResult.AlreadyPlaying() -> sendError(connection, ErrorCode.ALREADY_PLAYING);
            case StartResult.NoLevel() -> sendError(connection, ErrorCode.NO_LEVEL);
            case StartResult.NoDaily() -> sendError(connection, ErrorCode.NO_DAILY);
        }
    }

    private void hint(RoomConnections.Connection connection) {
        Optional<HintResult> asked = game.hint(connection.roomCode());
        if (asked.isEmpty()) return;
        switch (asked.get()) {
            case HintResult.Hinted hint -> connections.broadcast(connection.roomCode(), ProtocolMapper.toHint(hint));
            case HintResult.NoneLeft() -> sendError(connection, ErrorCode.NO_HINTS_LEFT);
            case HintResult.NotPlaying() -> { }
        }
    }

    private void giveUp(RoomConnections.Connection connection) {
        Optional<GiveUpResult> gaveUp = game.giveUp(connection.roomCode(), connection.player().id());
        if (gaveUp.isEmpty()) return;
        switch (gaveUp.get()) {
            case GiveUpResult.Ended(RoundResult result) ->
                    connections.broadcast(connection.roomCode(), new ServerMessage.RoundOver(ProtocolMapper.toResult(result)));
            case GiveUpResult.NotHost() -> sendError(connection, ErrorCode.NOT_HOST);
            case GiveUpResult.NotPlaying() -> { }
        }
    }

    private void click(RoomConnections.Connection connection, double x, double y) {
        Point point;
        try {
            point = new Point(x, y);
        } catch (IllegalArgumentException e) {
            sendError(connection, ErrorCode.BAD_CLICK);
            return;
        }

        Optional<ClickOutcome> clicked = game.click(connection.roomCode(), connection.player().id(), point);
        if (clicked.isEmpty()) return;
        switch (clicked.get()) {
            case ClickOutcome.Found(HiddenObject object, String playerId) ->
                    connections.broadcast(connection.roomCode(), new ServerMessage.Found(ProtocolMapper.toFound(object, playerId)));
            case ClickOutcome.RoundOver(HiddenObject lastObject, String playerId, RoundResult result) -> {
                connections.broadcast(connection.roomCode(), new ServerMessage.Found(ProtocolMapper.toFound(lastObject, playerId)));
                connections.broadcast(connection.roomCode(), new ServerMessage.RoundOver(ProtocolMapper.toResult(result)));
            }
            case ClickOutcome.Miss(Point missed, Duration cooldown) ->
                    connections.send(connection, new ServerMessage.Miss(missed.x(), missed.y(), cooldown.toMillis()));
            case ClickOutcome.CoolingDown _ -> sendError(connection, ErrorCode.COOLING_DOWN);
            case ClickOutcome.AlreadyFound _, ClickOutcome.NotPlaying _ -> { }
        }
    }

    private void sendError(RoomConnections.Connection connection, ErrorCode code) {
        connections.send(connection, new ServerMessage.ErrorMessage(code));
    }

    private void reject(WebSocketSession session, CloseStatus status) throws IOException {
        connections.unregister(session.getId());
        session.close(status);
    }
}
