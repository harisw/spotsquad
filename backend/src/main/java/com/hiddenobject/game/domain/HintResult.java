package com.hiddenobject.game.domain;

public sealed interface HintResult {
    /** {@code area} is the part of the picture the object is in, not its region: that would be the answer. */
    record Hinted(HiddenObject object, Rect area, int hintsLeft) implements HintResult {}
    record NoneLeft() implements HintResult {}
    record NotPlaying() implements HintResult {}
}
