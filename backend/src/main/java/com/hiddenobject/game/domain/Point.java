package com.hiddenobject.game.domain;

public record Point(double x, double y) {
    public Point {
        if (!(x >= 0 && x <= 1 && y >= 0 && y <= 1)) {
            throw new IllegalArgumentException("Point must be within 0..1, got (%s, %s) ".formatted(x, y));
        }
    }
}
