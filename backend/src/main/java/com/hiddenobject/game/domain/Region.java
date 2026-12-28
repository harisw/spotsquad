package com.hiddenobject.game.domain;

public sealed interface Region permits Rect, Ellipse {
    boolean contains(Point p);

    Point center();

    /** Both shapes are stored the same way: as a bounding box. */
    static Region of(Shape shape, double x, double y, double w, double h) {
        return switch (shape) {
            case RECT -> new Rect(x, y, w, h);
            case ELLIPSE -> new Ellipse(x + w / 2, y + h / 2, w / 2, h / 2);
        };
    }

    enum Shape { RECT, ELLIPSE }
}

