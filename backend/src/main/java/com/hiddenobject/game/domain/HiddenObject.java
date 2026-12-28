package com.hiddenobject.game.domain;

/** {@code meaning} is null for an object nobody has described yet. */
public record HiddenObject(String slug, String name, String meaning, Region region) {
}
