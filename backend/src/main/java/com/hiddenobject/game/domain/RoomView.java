package com.hiddenobject.game.domain;

import java.util.List;
import java.util.Map;

public record RoomView(String code, RoomState state, String hostId, List<PlayerView> players,
                       Level level, Map<String, String> foundBy) {
    public record PlayerView(Player player, boolean online) {}
}