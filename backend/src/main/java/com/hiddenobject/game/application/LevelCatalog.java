package com.hiddenobject.game.application;

import com.hiddenobject.game.domain.DailySummary;
import com.hiddenobject.game.domain.Difficulty;
import com.hiddenobject.game.domain.Level;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Port: the game asks for a level, without knowing where levels are stored.
 * The catalog module implements it with Postgres; tests use a fake.
 */
public interface LevelCatalog {
    /** Any level that isn't a daily puzzle of this week or of a day to come. Empty when no level is left. */
    Optional<Level> findRandomLevel(Difficulty difficulty, LocalDate today, String locale);

    /** Empty when that day has no puzzle. Doesn't check whether the day is in the current week. */
    Optional<Level> findDailyLevel(LocalDate date, String locale);

    /** The puzzles of the {@link com.hiddenobject.game.domain.LastSevenDays} of {@code today}, newest first. */
    List<DailySummary> findDailiesOfWeek(LocalDate today);

    /** A player's second report of a level replaces the first. False if there is no such level (any more). */
    boolean report(long levelId, String playerId, String reason);
}
