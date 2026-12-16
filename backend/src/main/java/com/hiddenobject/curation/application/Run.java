package com.hiddenobject.curation.application;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * One generation run, as the pipeline reports it.
 *
 * @param style   as asked for: empty means a random one for each level
 * @param error   why it failed or stopped early, else empty
 * @param traceId empty when tracing is off
 */
public record Run(String id, Status status, String theme, String style, int difficulty, long seed, List<Level> levels,
                  String error, String traceId, Instant createdAt) {
    private static final String DAILY = "daily-";

    public enum Status { QUEUED, RUNNING, SUCCEEDED, FAILED }

    public enum LevelStatus { PENDING, RUNNING, BUILT, REJECTED, FAILED }

    /**
     * @param name  also its folder in the drafts bucket, and its slug once it's in the catalog
     * @param style the one it is drawn in
     */
    public record Level(String name, String style, LevelStatus status, String error, List<ModelCall> calls) {}

    /** @param model the one that answered, which is not always the first choice */
    public record ModelCall(String capability, String provider, String model, Duration duration) {}

    public Run {
        levels = List.copyOf(levels);
    }

    /** The id is the date, so a date can never get two runs. */
    public static String dailyId(LocalDate date) {
        return DAILY + date;
    }

    /** The day this run makes the puzzle for. Empty for a run started by hand. */
    public Optional<LocalDate> dailyDate() {
        if (!id.startsWith(DAILY)) return Optional.empty();
        try {
            return Optional.of(LocalDate.parse(id.substring(DAILY.length())));
        } catch (DateTimeException notADate) {
            return Optional.empty();
        }
    }

    /** Whether starting it again would make the levels that are missing. A rejected level isn't tried again. */
    public boolean canContinue() {
        return status == Status.FAILED && levels.stream()
                .anyMatch(level -> level.status() == LevelStatus.PENDING || level.status() == LevelStatus.FAILED);
    }

    /** Whether the pipeline is done with it. */
    public boolean isOver() {
        return status == Status.SUCCEEDED || status == Status.FAILED;
    }
}
