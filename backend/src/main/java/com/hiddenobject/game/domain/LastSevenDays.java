package com.hiddenobject.game.domain;

import java.time.LocalDate;

/** The days whose daily puzzle can be played today: today and the six days before it. */
public record LastSevenDays(LocalDate today) {
    private static final int DAYS = 7;

    public LocalDate firstDay() {
        return today.minusDays(DAYS - 1);
    }

    public boolean contains(LocalDate date) {
        return !date.isBefore(firstDay()) && !date.isAfter(today);
    }
}
