package com.hiddenobject.game.ws.protocol;

import com.hiddenobject.game.domain.*;

import java.util.List;

public final class ProtocolMapper {
    private ProtocolMapper() {}

    public static ServerMessage.Snapshot snapshot(RoomView view, String youId) {
        List<ServerMessage.PlayerDto> players = view.players().stream()
                .map(p -> new ServerMessage.PlayerDto(p.player().id(),
                        p.player().nickname(), p.online()))
                .toList();
        Level level = view.level();
        List<ServerMessage.FoundDto> found = level == null ? List.of() :
                level.objects().stream()
                        .filter(o -> view.foundBy().containsKey(o.slug()))
                        .map(o -> found(o, view.foundBy().get(o.slug())))
                        .toList();
        return new ServerMessage.Snapshot(view.code(), youId, view.state(), view.hostId(),
                players, level == null ? null : level(level), found);
    }

    public static ServerMessage.LevelDto level(Level level) {
        List<ServerMessage.ObjectDto> objects = level.objects().stream()
                .map(o -> new ServerMessage.ObjectDto(o.slug(), o.name()))
                .toList();
        return new ServerMessage.LevelDto(level.imageUrl(), level.width(), level.height(), objects);
    }

    public static ServerMessage.FoundDto found(HiddenObject object, String playerId) {
        return new ServerMessage.FoundDto(object.slug(), playerId, region(object.region()));
    }

    static ServerMessage.RegionDto region(Region region) {
        return switch (region) {
            case Rect(var x, var y, var w, var h) -> new ServerMessage.RegionDto("rect", x, y, w, h);
            case Ellipse(var cx, var cy, var rx, var ry) -> new ServerMessage.RegionDto("ellipse", cx - rx, cy - ry,
                    2 * rx, 2 * ry);
        };
    }
}
