package com.hiddenobject.curation.application;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * @param style   empty: a random one for each level
 * @param traceId empty when tracing is off
 */
public record Run(String id, Status status, String theme, String style, int difficulty, long seed, List<Level> levels,
                  String error, String traceId, Instant createdAt) {
    private static final String DAILY = "daily-";

    public enum Status { QUEUED, RUNNING, SUCCEEDED, FAILED }

    public enum LevelStatus { PENDING, RUNNING, BUILT, REJECTED, FAILED }

    /** @param name also its folder in the drafts bucket, and later its slug in the catalog */
    public record Level(String name, String style, LevelStatus status, String error, List<ModelCall> calls) {}

    public record ModelCall(String capability, String provider, String model, Duration duration) {}

    public Run {
        levels = List.copyOf(levels);
    }

    /** The id is the date, so a date can never get two runs. */
    public static String dailyId(LocalDate date) {
        return DAILY + date;
    }

    /** Empty for a run started by hand. */
    public Optional<LocalDate> dailyDate() {
        if (!id.startsWith(DAILY)) return Optional.empty();
        try {
            return Optional.of(LocalDate.parse(id.substring(DAILY.length())));
        } catch (DateTimeException notADate) {
            return Optional.empty();
        }
    }

    /** A rejected level isn't tried again. */
    public boolean canContinue() {
        return status == Status.FAILED && levels.stream()
                .anyMatch(level -> level.status() == LevelStatus.PENDING || level.status() == LevelStatus.FAILED);
    }

    public boolean isOver() {
        return status == Status.SUCCEEDED || status == Status.FAILED;
    }
}
