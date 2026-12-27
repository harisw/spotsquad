package com.hiddenobject.game.ws.protocol;

import com.hiddenobject.game.domain.*;

import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.List;

public final class ProtocolMapper {
    private ProtocolMapper() {}

    public static ServerMessage.Snapshot toSnapshot(RoomView view, String youId) {
        List<ServerMessage.PlayerDto> players = view.players().stream()
                .map(playerView -> new ServerMessage.PlayerDto(playerView.player().id(),
                        playerView.player().nickname(), playerView.online()))
                .toList();
        Level level = view.level();
        List<ServerMessage.FoundDto> found = level == null ? List.of() :
                level.objects().stream()
                        .filter(object -> view.foundBy().containsKey(object.slug()))
                        .map(object -> toFound(object, view.foundBy().get(object.slug())))
                        .toList();
        return new ServerMessage.Snapshot(view.code(), view.solo(), youId, view.state(), view.hostId(),
                players, level == null ? null : toRound(level, view.mode(), view.timeLeft(), view.hintsLeft()), found,
                view.result() == null ? null : toResult(view.result()));
    }

    public static ServerMessage.RoundDto toRound(Level level, GameMode mode, @Nullable Duration timeLeft, int hintsLeft) {
        return new ServerMessage.RoundDto(toLevel(level), mode, timeLeft == null ? null : timeLeft.toMillis(), hintsLeft);
    }

    public static ServerMessage.ResultDto toResult(RoundResult result) {
        List<ServerMessage.AnswerDto> unfound = result.unfound().stream()
                .map(object -> new ServerMessage.AnswerDto(object.slug(), toRegion(object.region())))
                .toList();
        return new ServerMessage.ResultDto(result.end(), result.elapsed().toMillis(),
                result.foundCountByPlayer(), unfound);
    }

    private static ServerMessage.LevelDto toLevel(Level level) {
        List<ServerMessage.ObjectDto> objects = level.objects().stream()
                .map(object -> new ServerMessage.ObjectDto(object.slug(), object.name(), object.meaning()))
                .toList();
        return new ServerMessage.LevelDto(level.id(), level.imageUrl(), level.width(), level.height(),
                level.difficulty().number(), objects);
    }

    public static ServerMessage.FoundDto toFound(HiddenObject object, String playerId) {
        return new ServerMessage.FoundDto(object.slug(), playerId, toRegion(object.region()));
    }

    public static ServerMessage.Hint toHint(HintResult.Hinted hint) {
        return new ServerMessage.Hint(hint.object().slug(), toRegion(hint.area()), hint.hintsLeft());
    }

    static ServerMessage.RegionDto toRegion(Region region) {
        return switch (region) {
            case Rect(var x, var y, var w, var h) -> new ServerMessage.RegionDto("rect", x, y, w, h);
            case Ellipse(var cx, var cy, var rx, var ry) -> new ServerMessage.RegionDto("ellipse", cx - rx, cy - ry,
                    2 * rx, 2 * ry);
        };
    }
}
