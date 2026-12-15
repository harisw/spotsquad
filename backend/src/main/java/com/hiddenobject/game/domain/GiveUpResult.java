package com.hiddenobject.game.domain;

public sealed interface GiveUpResult {
    record Ended(RoundResult result) implements GiveUpResult {}
    record NotHost() implements GiveUpResult {}
    record NotPlaying() implements GiveUpResult {}
}
