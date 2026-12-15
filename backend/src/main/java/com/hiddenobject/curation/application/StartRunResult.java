package com.hiddenobject.curation.application;

public sealed interface StartRunResult {
    record Started(Run run) implements StartRunResult {}
    /** Another run is going on. The pipeline does one at a time. */
    record Busy() implements StartRunResult {}
    record Refused(String reason) implements StartRunResult {}
    record Unavailable() implements StartRunResult {}
}
