package com.hiddenobject.game.domain;

import java.time.LocalDate;

/** What the lobby shows about a daily puzzle before anyone plays it. */
public record DailySummary(LocalDate date, Difficulty difficulty, String theme) {
}
