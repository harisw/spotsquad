package com.hiddenobject.game.ws.protocol;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.hiddenobject.game.domain.GameMode;
import com.hiddenobject.game.domain.RoomState;
import com.hiddenobject.game.domain.RoundEnd;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = ServerMessage.Snapshot.class, name = "snapshot"),
        @JsonSubTypes.Type(value = ServerMessage.PlayerJoined.class, name = "player_joined"),
        @JsonSubTypes.Type(value = ServerMessage.PlayerLeft.class, name = "player_left"),
        @JsonSubTypes.Type(value = ServerMessage.RoundStarted.class, name = "round_started"),
        @JsonSubTypes.Type(value = ServerMessage.Found.class, name = "found"),
        @JsonSubTypes.Type(value = ServerMessage.Miss.class, name = "miss"),
        @JsonSubTypes.Type(value = ServerMessage.Hint.class, name = "hint"),
        @JsonSubTypes.Type(value = ServerMessage.RoundOver.class, name = "round_over"),
        @JsonSubTypes.Type(value = ServerMessage.ErrorMessage.class, name = "error"),
        @JsonSubTypes.Type(value = ServerMessage.Ping.class, name = "ping")
})
public interface ServerMessage {
    record Snapshot(String code, boolean solo, String youId, RoomState state, @Nullable String hostId,
                    List<PlayerDto> players, @Nullable RoundDto round, List<FoundDto> found,
                    @Nullable ResultDto result) implements ServerMessage {}
    record PlayerJoined(PlayerDto player, String hostId) implements ServerMessage {}
    record PlayerLeft(String playerId, @Nullable String hostId) implements ServerMessage {}
    record RoundStarted(RoundDto round) implements ServerMessage {}
    record Found(FoundDto found) implements ServerMessage {}
    record Miss(double x, double y, long cooldownMs) implements ServerMessage {}
    /** {@code area} is only roughly where the object is. */
    record Hint(String slug, RegionDto area, int hintsLeft) implements ServerMessage {}
    record RoundOver(ResultDto result) implements ServerMessage {}
    record ErrorMessage(ErrorCode code) implements ServerMessage {}
    /**
     * Every few seconds, so a browser can tell a quiet room from a server that vanished. A socket to a machine that
     * died never closes by itself, and without this the player would sit in front of a frozen room.
     */
    record Ping() implements ServerMessage {}

    record PlayerDto(String id, String nickname, boolean online) {}
    /** Time left, not a deadline: the browser's clock may disagree with ours. Null when no clock is running. */
    record RoundDto(LevelDto level, GameMode mode, @Nullable Long timeLeftMs, int hintsLeft) {}
    record LevelDto(long id, String imageUrl, int width, int height, int difficulty, List<ObjectDto> objects) {}
    record ObjectDto(String slug, String name, @Nullable String meaning) {} // no region: the answer key stays on the server
    record FoundDto(String slug, String by, RegionDto region) {}
    /** Only ever sent once the round is over: {@code unfound} is the rest of the answer key. */
    record ResultDto(RoundEnd end, long elapsedMs, Map<String, Integer> foundBy, List<AnswerDto> unfound) {}
    record AnswerDto(String slug, RegionDto region) {}
    record RegionDto(String shape, double x, double y, double w, double h) {}

    /** Every error the server sends. An enum, so the generated TypeScript is a union the client can switch on. */
    enum ErrorCode {
        @JsonProperty("bad_message") BAD_MESSAGE,
        @JsonProperty("server_error") SERVER_ERROR,
        @JsonProperty("not_host") NOT_HOST,
        @JsonProperty("already_playing") ALREADY_PLAYING,
        @JsonProperty("no_level") NO_LEVEL,
        @JsonProperty("no_daily") NO_DAILY,
        @JsonProperty("bad_click") BAD_CLICK,
        @JsonProperty("cooling_down") COOLING_DOWN,
        @JsonProperty("no_hints_left") NO_HINTS_LEFT,
    }
}
