package com.hiddenobject.curation.application;

import java.time.LocalDate;
import java.util.Optional;

public sealed interface ApproveResult {
    /**
     * @param date      the day it's the daily puzzle, if it is one
     * @param cleanedUp false when the draft couldn't be deleted. Approving again finishes it, or the bucket does in time
     */
    record Approved(Optional<LocalDate> date, boolean cleanedUp) implements ApproveResult {}
    record Invalid(String reason) implements ApproveResult {}
    /** There is no such draft, and no such level either. */
    record NotFound() implements ApproveResult {}
}
