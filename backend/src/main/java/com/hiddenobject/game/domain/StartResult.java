package com.hiddenobject.game.domain;

public sealed interface StartResult {
    record Started(Level level) implements StartResult {}
    record NotHost() implements StartResult {}
    record AlreadyPlaying() implements StartResult {}
}
