package com.hiddenobject.game.domain;

import java.time.Duration;
import java.util.Map;

public sealed interface ClickOutcome {
    record Found(HiddenObject object, String playedId) implements ClickOutcome {}
    record RoundOver(HiddenObject lastObject, String playerId, Duration elapsed, Map<String, Integer> foundCountByPlayer)
        implements ClickOutcome {}
    record Miss(Point point, Duration cooldown) implements ClickOutcome {}
    record CoolingDown(Duration remaining) implements ClickOutcome {}
    record AlreadyFound() implements ClickOutcome {}
    record NotPlaying() implements ClickOutcome {}

}
