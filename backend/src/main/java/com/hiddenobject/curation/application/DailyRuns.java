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

/** Starts a run for each of the next days. It publishes nothing: a person has to approve what the models draw. */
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

    public Optional<LocalDate> findTodayWithoutPuzzle() {
        LocalDate today = today();
        return published.hasDaily(today) ? Optional.empty() : Optional.of(today);
    }

    /** Safe to repeat: a run's id is its date, so a day never gets two. */
    public void startMissing() {
        for (int ahead = 1; ahead <= settings.leadDays(); ahead++) {
            LocalDate date = today().plusDays(ahead);
            if (published.hasDaily(date) || !needsRun(date)) continue;
            if (!startRun(date)) return; // the next tick tries again
        }
    }

    /** Also when a run stopped early: the same id continues it. */
    private boolean needsRun(LocalDate date) {
        Optional<SavedRun> saved = drafts.findRun(Run.dailyId(date));
        return saved.isEmpty() || saved.get().run().status() != Run.Status.SUCCEEDED;
    }

    private boolean startRun(LocalDate date) {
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
