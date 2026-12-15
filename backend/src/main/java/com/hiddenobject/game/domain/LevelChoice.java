package com.hiddenobject.game.domain;

import java.time.LocalDate;

/** What the host wants to play next. */
public sealed interface LevelChoice {
    record Random(Difficulty difficulty) implements LevelChoice {}
    record Daily(LocalDate date) implements LevelChoice {}
}
