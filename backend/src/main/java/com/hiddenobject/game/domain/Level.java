package com.hiddenobject.game.domain;

import java.util.List;

public record Level(long id, String imageUrl, int width, int height, Difficulty difficulty,
                    List<HiddenObject> objects) {
    public Level {
        objects = List.copyOf(objects);
        if (objects.isEmpty()) throw new IllegalArgumentException("A level needs objects");
    }
}
