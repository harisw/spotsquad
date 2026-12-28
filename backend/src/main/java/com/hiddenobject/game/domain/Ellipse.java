package com.hiddenobject.game.domain;

public record Ellipse(double cx, double cy, double rx, double ry) implements Region {
    public Ellipse {
        if (rx <= 0 || ry <= 0) throw new IllegalArgumentException("Ellipse needs positive radii");
    }

    @Override
    public boolean contains(Point p) {
        double dx = (p.x() - cx) / rx;
        double dy = (p.y() - cy) / ry;
        return dx * dx + dy * dy <= 1.0;
    }

    @Override
    public Point center() {
        return new Point(cx, cy);
    }
}
