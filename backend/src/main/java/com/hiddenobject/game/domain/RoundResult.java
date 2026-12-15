package com.hiddenobject.game.domain;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/** How a finished round went. It holds the answers nobody found, so it must not exist before the round is over. */
public record RoundResult(RoundEnd end, Duration elapsed, Map<String, Integer> foundCountByPlayer,
                          List<HiddenObject> unfound) {
    public RoundResult {
        foundCountByPlayer = Map.copyOf(foundCountByPlayer);
        unfound = List.copyOf(unfound);
    }
}
