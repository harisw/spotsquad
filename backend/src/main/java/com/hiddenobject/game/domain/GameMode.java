package com.hiddenobject.game.domain;

import java.time.Duration;
import java.util.Optional;

public enum GameMode {
    COZY(null),
    TIME_ATTACK(Duration.ofMinutes(2));

    private final Duration timeLimit; // null: no limit

    GameMode(Duration timeLimit) {
        this.timeLimit = timeLimit;
    }

    public Optional<Duration> timeLimit() {
        return Optional.ofNullable(timeLimit);
    }
}
