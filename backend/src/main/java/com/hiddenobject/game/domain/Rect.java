package com.hiddenobject.game.domain;

public record Rect(double x, double y, double w, double h) implements Region {
    public Rect {
        if (w <= 0 || h <= 0) throw new IllegalArgumentException("Rect needs a positive size");
    }

    @Override
    public boolean contains(Point p) {
        return p.x() >= x && p.x() <= x + w && p.y() >= y && p.y() <= y + h;
    }

    @Override
    public Point center() {
        return new Point(x + w / 2, y + h / 2);
    }
}
