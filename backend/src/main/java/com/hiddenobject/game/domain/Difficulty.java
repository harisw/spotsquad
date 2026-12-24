package com.hiddenobject.game.domain;

/** How hard a level is, 1 being the easiest. The pipeline's difficulty.py says what each number means. */
public record Difficulty(int number) {
    public static final int HARDEST = 3;
    public static final int EASIEST = 1;

    public Difficulty {
        if (number < EASIEST || number > HARDEST) {
            throw new IllegalArgumentException("Difficulty must be between " + EASIEST + " and " + HARDEST + ": " + number);
        }
    }
}
