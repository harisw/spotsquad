package com.hiddenobject.game.application;

import com.hiddenobject.game.domain.DailySummary;

import java.time.LocalDate;
import java.util.List;

/** The dailies that can be played today, newest first. The newest one isn't today's when today has none yet. */
public record WeekOfDailies(LocalDate today, List<DailySummary> dailies) {
}
