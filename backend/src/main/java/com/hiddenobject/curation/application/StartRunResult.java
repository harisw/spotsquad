package com.hiddenobject.curation.application;

public sealed interface StartRunResult {
    record Started(Run run) implements StartRunResult {}
    /** It can't even wait for its turn: too many others do. */
    record QueueFull(String reason) implements StartRunResult {}
    record Refused(String reason) implements StartRunResult {}
    record Unavailable() implements StartRunResult {}
}
