package com.hiddenobject.curation.application;

import com.hiddenobject.catalog.importer.PublishedLevels;
import com.hiddenobject.curation.CurationProperties;
import com.hiddenobject.curation.application.Drafts.SavedRun;
import com.hiddenobject.curation.application.Pipeline.RunRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DailyRunsTest {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 16);

    private final Map<String, Run> saved = new HashMap<>();
    private final Map<LocalDate, String> approved = new HashMap<>();
    private final List<RunRequest> started = new ArrayList<>();
    private final Drafts drafts = mock();
    private final Pipeline pipeline = mock();
    private final PublishedLevels published = mock();
    private Instant now = Instant.parse("2026-12-16T03:00:00Z");
    private Run.Status outcome = Run.Status.SUCCEEDED;

    @BeforeEach
    void aPipelineThatFinishesEveryRunAtOnce() {
        when(drafts.findRun(anyString())).thenAnswer(call ->
                Optional.ofNullable(saved.get(call.<String>getArgument(0))).map(run -> new SavedRun(run, Set.of(), Map.of())));
        when(published.hasDaily(any())).thenAnswer(call -> approved.containsKey(call.<LocalDate>getArgument(0)));
        when(published.findDailyTheme(any())).thenAnswer(call -> Optional.ofNullable(approved.get(call.<LocalDate>getArgument(0))));
        when(pipeline.getThemes()).thenReturn(List.of("market", "park", "beach"));
        when(pipeline.start(any())).thenAnswer(call -> {
            RunRequest request = call.getArgument(0);
            started.add(request);
            Run run = run(request.runId(), outcome, request.theme());
            saved.put(run.id(), run);
            return new StartRunResult.Started(run);
        });
    }

    @Test
    void startsOneRunPerMissingDayHoweverOftenItIsCalled() {
        tick();
        tick();
        assertThat(ids()).containsExactly("daily-2026-12-17", "daily-2026-12-18", "daily-2026-12-19");

        now = now.plusSeconds(24 * 60 * 60);
        tick();
        assertThat(ids()).hasSize(4).endsWith("daily-2026-12-20");
        assertThat(started).extracting(RunRequest::style).containsOnly("animated-3d"); // the configured one
    }

    @Test
    void leavesCoveredDaysAlone() {
        approved.put(TODAY.plusDays(1), "market");
        saved.put("daily-2026-12-18", run("daily-2026-12-18", Run.Status.SUCCEEDED, "park")); // waits for review
        tick();
        assertThat(ids()).containsExactly("daily-2026-12-19");
    }

    @Test
    void continuesARunThatStoppedEarly() {
        outcome = Run.Status.FAILED;
        tick();
        outcome = Run.Status.SUCCEEDED;
        tick();
        tick();
        assertThat(ids()).hasSize(6).startsWith("daily-2026-12-17", "daily-2026-12-18", "daily-2026-12-19");
    }

    @Test
    void waitsForTheNextTickWhenTheQueueIsFullOrThePipelineIsDown() {
        doReturn(new StartRunResult.QueueFull("10 runs")).when(pipeline).start(any());
        tick();
        verify(pipeline, times(1)).start(any()); // the other days would be refused too

        when(pipeline.getThemes()).thenThrow(new Pipeline.PipelineUnavailableException(new RuntimeException()));
        tick();
        verify(pipeline, times(1)).start(any());
    }

    @Test
    void neverRepeatsTheThemeOfTheDayBefore() {
        approved.put(TODAY, "park");
        List<String> themes = new ArrayList<>(List.of("park"));
        for (int day = 0; day < 60; day++) {
            tick();
            now = now.plusSeconds(24 * 60 * 60);
        }
        started.forEach(request -> themes.add(request.theme()));
        for (int i = 1; i < themes.size(); i++) assertThat(themes.get(i)).isNotEqualTo(themes.get(i - 1));
        assertThat(themes).contains("market", "park", "beach");
    }

    @Test
    void theOnlyThemeMayRepeat() {
        when(pipeline.getThemes()).thenReturn(List.of("market"));
        tick();
        assertThat(started).extracting(RunRequest::theme).containsOnly("market").hasSize(3);
    }

    @Test
    void theSameDateAlwaysGetsTheSameTheme() {
        tick();
        List<RunRequest> first = List.copyOf(started);
        started.clear();
        saved.clear();
        tick();
        assertThat(started).isEqualTo(first);
    }

    @Test
    void theDayChangesAtMidnightInTheConfiguredZone() {
        now = Instant.parse("2026-12-16T15:30:00Z"); // half past midnight on the 17th in Seoul
        assertThat(dailies().findTodayWithoutPuzzle()).hasValue(LocalDate.of(2026, 12, 17));
        tick();
        assertThat(ids()).startsWith("daily-2026-12-18");
    }

    private void tick() {
        dailies().startMissing();
    }

    private DailyRuns dailies() {
        var daily = new CurationProperties.Daily(true, SEOUL, 3, 2, "animated-3d", 3);
        var admin = new CurationProperties.Admin("", "", "localhost", "http://localhost:8080");
        return new DailyRuns(drafts, pipeline, published, new CurationProperties(admin, daily, "", "", ""),
                Clock.fixed(now, ZoneId.of("UTC")));
    }

    private List<String> ids() {
        return started.stream().map(RunRequest::runId).toList();
    }

    private static Run run(String id, Run.Status status, String theme) {
        return new Run(id, status, theme, "", 2, 7, List.of(), "", "", Instant.EPOCH);
    }
}
