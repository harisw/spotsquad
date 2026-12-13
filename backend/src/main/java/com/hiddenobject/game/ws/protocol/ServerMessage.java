package com.hiddenobject.game.ws.protocol;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.hiddenobject.game.domain.RoomState;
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
        @JsonSubTypes.Type(value = ServerMessage.RoundOver.class, name = "round_over"),
        @JsonSubTypes.Type(value = ServerMessage.ErrorMessage.class, name = "error")
})
public interface ServerMessage {
    record Snapshot(String code, String youId, RoomState state, @Nullable String hostId,
                    List<PlayerDto> players, @Nullable LevelDto level, List<FoundDto> found) implements ServerMessage {}
    record PlayerJoined(PlayerDto player) implements ServerMessage {}
    record PlayerLeft(String playerId, @Nullable String hostId) implements ServerMessage {}
    record RoundStarted(LevelDto level) implements ServerMessage {}
    record Found(FoundDto found) implements ServerMessage {}
    record Miss(double x, double y, long cooldownMs) implements ServerMessage {}
    record RoundOver(long elapsedMs, Map<String, Integer> foundBy) implements ServerMessage {}
    record ErrorMessage(ErrorCode code) implements ServerMessage {}

    record PlayerDto(String id, String nickname, boolean online) {}
    record LevelDto(String imageUrl, int width, int height, List<ObjectDto> objects) {}
    record ObjectDto(String slug, String name) {}            // no region: the answer key stays on the server
    record FoundDto(String slug, String by, RegionDto region) {}
    record RegionDto(String shape, double x, double y, double w, double h) {}

    /** Every error the server sends. An enum, so the generated TypeScript is a union the client can switch on. */
    enum ErrorCode {
        @JsonProperty("bad_message") BAD_MESSAGE,
        @JsonProperty("server_error") SERVER_ERROR,
        @JsonProperty("not_host") NOT_HOST,
        @JsonProperty("already_playing") ALREADY_PLAYING,
        @JsonProperty("bad_click") BAD_CLICK,
        @JsonProperty("cooling_down") COOLING_DOWN,
    }
}
