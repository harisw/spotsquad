package com.hiddenobject.game.domain;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * {@code level} and {@code mode} are null before the first round, {@code timeLeft} when no clock is running,
 * and {@code result} until the round is over.
 */
public record RoomView(String code, boolean solo, RoomState state, String hostId, List<PlayerView> players,
                       Level level, GameMode mode, Duration timeLeft, Map<String, String> foundBy,
                       int hintsLeft, RoundResult result) {
    public record PlayerView(Player player, boolean online) {}
}