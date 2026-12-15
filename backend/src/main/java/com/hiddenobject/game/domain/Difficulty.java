package com.hiddenobject.game.domain;

/** How hard a level is, 1 being the easiest. The pipeline's difficulty.py says what each number means. */
public record Difficulty(int number) {
    public static final int HARDEST = 3;

    public Difficulty {
        if (number < 1 || number > HARDEST) {
            throw new IllegalArgumentException("Difficulty must be between 1 and " + HARDEST + ": " + number);
        }
    }
}
