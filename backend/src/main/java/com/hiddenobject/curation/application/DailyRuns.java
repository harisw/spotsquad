package com.hiddenobject.curation.application;

import com.hiddenobject.catalog.importer.PublishedLevels;
import com.hiddenobject.curation.CurationProperties;
import com.hiddenobject.curation.application.Drafts.SavedRun;
import com.hiddenobject.curation.application.Pipeline.RunRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.SplittableRandom;

/**
 * Sees to it that the next days each have a run to pick a puzzle from. It only starts runs: nothing is published
 * until someone approves it, because a model can draw something unfair or inappropriate.
 */
@Service
public class DailyRuns {
    private static final Logger log = LoggerFactory.getLogger(DailyRuns.class);

    private final Drafts drafts;
    private final Pipeline pipeline;
    private final PublishedLevels published;
    private final CurationProperties.Daily settings;
    private final Clock clock;

    DailyRuns(Drafts drafts, Pipeline pipeline, PublishedLevels published, CurationProperties curation, Clock clock) {
        this.drafts = drafts;
        this.pipeline = pipeline;
        this.published = published;
        this.settings = curation.daily();
        this.clock = clock;
    }

    /** Today, when it has no approved puzzle. The lobby then shows the newest one of the week. */
    public Optional<LocalDate> findTodayWithoutPuzzle() {
        LocalDate today = today();
        return published.findDailyTheme(today).isPresent() ? Optional.empty() : Optional.of(today);
    }

    /** Safe to call at any time and as often as you like: a run's id is its date, so a day never gets two. */
    public void startMissing() {
        for (int ahead = 1; ahead <= settings.leadDays(); ahead++) {
            LocalDate date = today().plusDays(ahead);
            if (published.findDailyTheme(date).isPresent() || !needsTheMachine(date)) continue;
            if (!start(date)) return; // full or down: the next tick tries again
        }
    }

    /** No run yet, or one that stopped early: the same id continues it. A finished one waits for a person. */
    private boolean needsTheMachine(LocalDate date) {
        Optional<SavedRun> saved = drafts.findRun(Run.dailyId(date));
        return saved.isEmpty() || saved.get().run().status() != Run.Status.SUCCEEDED;
    }

    private boolean start(LocalDate date) {
        List<String> themes;
        try {
            themes = pipeline.getThemes();
        } catch (Pipeline.PipelineUnavailableException e) {
            log.warn("No daily run for {}: the pipeline doesn't answer", date);
            return false;
        }
        if (themes.isEmpty()) {
            log.warn("No daily run for {}: the pipeline has no themes", date);
            return false;
        }
        var request = new RunRequest(Run.dailyId(date), chooseTheme(date, themes), settings.style(),
                settings.levelsPerRun(), date.toEpochDay(), settings.difficulty());
        return switch (pipeline.start(request)) {
            case StartRunResult.Started(Run run) -> {
                log.info("Daily run {} with theme {} is {}", run.id(), run.theme(), run.status());
                yield true;
            }
            case StartRunResult.QueueFull(String reason) -> false;
            case StartRunResult.Unavailable() -> false;
            case StartRunResult.Refused(String reason) -> {
                log.error("The pipeline refused the daily run for {}: {}", date, reason);
                yield false;
            }
        };
    }

    /** Random, but the same for a date every time, and never the theme of the day before if there's another. */
    private String chooseTheme(LocalDate date, List<String> themes) {
        Optional<String> dayBefore = findTheme(date.minusDays(1));
        List<String> candidates = new ArrayList<>(themes.stream().sorted().toList());
        if (candidates.size() > 1) dayBefore.ifPresent(candidates::remove);
        // Not java.util.Random: with seeds this close together, its first numbers are nearly the same.
        return candidates.get(new SplittableRandom(date.toEpochDay()).nextInt(candidates.size()));
    }

    private Optional<String> findTheme(LocalDate date) {
        return published.findDailyTheme(date)
                .or(() -> drafts.findRun(Run.dailyId(date)).map(saved -> saved.run().theme()));
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(settings.zone()));
    }
}
