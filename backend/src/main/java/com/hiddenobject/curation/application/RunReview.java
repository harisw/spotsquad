package com.hiddenobject.curation.application;

import java.util.List;

/** A run with what became of each level. */
public record RunReview(Run run, List<LevelReview> levels) {

    /** Worked out from where the level is now, never stored: run.json belongs to the pipeline. */
    public enum State { NOT_BUILT, WAITING, APPROVED, APPROVED_DRAFT_LEFT, REJECTED }

    public record LevelReview(Run.Level level, State state) {}

    public long waiting() {
        return levels.stream().filter(level -> level.state() == State.WAITING).count();
    }
}
