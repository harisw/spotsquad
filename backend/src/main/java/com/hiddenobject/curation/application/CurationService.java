package com.hiddenobject.curation.application;

import com.hiddenobject.catalog.importer.BundleFiles;
import com.hiddenobject.catalog.importer.InvalidBundleException;
import com.hiddenobject.catalog.importer.LevelImporter;
import com.hiddenobject.catalog.importer.PublishedLevels;
import com.hiddenobject.curation.application.Drafts.SavedRun;
import com.hiddenobject.curation.application.RunReview.LevelReview;
import com.hiddenobject.curation.application.RunReview.State;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class CurationService {
    private static final Logger log = LoggerFactory.getLogger(CurationService.class);

    private final Drafts drafts;
    private final LevelImporter importer;
    private final PublishedLevels published;

    CurationService(Drafts drafts, LevelImporter importer, PublishedLevels published) {
        this.drafts = drafts;
        this.importer = importer;
        this.published = published;
    }

    public List<RunReview> findRuns() {
        return drafts.findRuns().stream().map(this::review).toList();
    }

    public Optional<RunReview> findRun(String runId) {
        return drafts.findRun(runId).map(this::review);
    }

    /** @param live from the pipeline, so it can be newer than the saved run */
    public RunReview review(Run live) {
        return review(drafts.findRun(live.id())
                .map(saved -> new SavedRun(live, saved.waitingLevels(), saved.rejectedPictures()))
                .orElse(new SavedRun(live, Set.of(), Map.of())));
    }

    private RunReview review(SavedRun saved) {
        Set<String> inCatalog = published.findExisting(saved.run().levels().stream().map(Run.Level::name).toList());
        List<LevelReview> levels = saved.run().levels().stream()
                .map(level -> new LevelReview(level, state(level, saved.waitingLevels(), inCatalog),
                        saved.rejectedPictures().getOrDefault(level.name(), 0)))
                .toList();
        return new RunReview(saved.run(), levels);
    }

    private static State state(Run.Level level, Set<String> waitingLevels, Set<String> inCatalog) {
        boolean hasDraft = waitingLevels.contains(level.name());
        if (inCatalog.contains(level.name())) return hasDraft ? State.APPROVED_DRAFT_LEFT : State.APPROVED;
        if (hasDraft) return State.WAITING;
        return level.status() == Run.LevelStatus.BUILT ? State.REJECTED : State.NOT_BUILT;
    }

    /** Deletes the draft last, so after a failure it can be approved again. */
    public ApproveResult approve(String runId, String level) {
        Optional<LocalDate> dailyDate = drafts.findRun(runId).flatMap(saved -> saved.run().dailyDate());
        Optional<BundleFiles> bundle = drafts.findBundle(runId, level);
        if (bundle.isEmpty()) {
            if (published.findExisting(List.of(level)).isEmpty()) return new ApproveResult.NotFound();
            return new ApproveResult.Approved(published.findFeaturedDate(level), true);
        }
        try {
            importer.checkBundle(level, bundle.get());
            drafts.copyToApproved(runId, level);
            importer.importBundle(bundle.get());
        } catch (InvalidBundleException invalid) {
            return new ApproveResult.Invalid(String.valueOf(invalid.getMessage()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        // Only one level of the run can have the day. The others join the random pool.
        dailyDate.ifPresent(date -> published.feature(level, date));
        log.info("Approved level {} of run {}", level, runId);
        return new ApproveResult.Approved(published.findFeaturedDate(level), deleteDraft(runId, level));
    }

    private boolean deleteDraft(String runId, String level) {
        try {
            drafts.delete(runId, level);
            return true;
        } catch (RuntimeException e) {
            log.warn("Level {} is approved, but its draft is still there", level, e);
            return false;
        }
    }

    /** For example approved on the command line, or before the database was replaced. */
    public List<String> findNotImported() {
        Set<String> approved = drafts.findApproved();
        Set<String> inCatalog = published.findExisting(approved);
        return approved.stream().filter(level -> !inCatalog.contains(level)).sorted().toList();
    }

    /** An invalid level doesn't stop the others. */
    public ImportResult importApproved(Collection<String> levels) {
        List<String> imported = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        for (String level : findNotImported()) {
            if (!levels.contains(level)) continue;
            try {
                BundleFiles bundle = drafts.findApprovedBundle(level).orElseThrow();
                importer.checkBundle(level, bundle);
                importer.importBundle(bundle);
                imported.add(level);
            } catch (InvalidBundleException invalid) {
                problems.add(level + ": " + invalid.getMessage());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return new ImportResult(imported, problems);
    }

    public void reject(String runId, String level) {
        drafts.delete(runId, level);
        log.info("Rejected level {} of run {}", level, runId);
    }

    /**
     * For good: the approved bundles go too, or the next import would bring the levels back. They go first, so after a
     * failure the levels are still listed and can be deleted again. Returns those that were in the game.
     */
    public Set<String> deleteLevels(Collection<String> levels) {
        Set<String> inCatalog = published.findExisting(levels);
        inCatalog.forEach(drafts::deleteApproved);
        published.delete(inCatalog);
        log.info("Deleted levels {}", inCatalog);
        return inCatalog;
    }

    public boolean hasDaily(LocalDate date) {
        return published.hasDaily(date);
    }
}
