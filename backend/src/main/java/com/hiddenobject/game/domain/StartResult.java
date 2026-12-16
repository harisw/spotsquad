package com.hiddenobject.game.domain;

public sealed interface StartResult {
    record Started(Level level, GameMode mode) implements StartResult {}
    record NotHost() implements StartResult {}
    record AlreadyPlaying() implements StartResult {}
    record NoLevel() implements StartResult {} // the catalog has none of that difficulty
    record NoDaily() implements StartResult {} // the date isn't in the current week, or that day has no puzzle
}
