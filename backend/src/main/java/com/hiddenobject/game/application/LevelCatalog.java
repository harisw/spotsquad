package com.hiddenobject.game.application;

import com.hiddenobject.game.domain.Level;

/**
 * Port: the game asks for a level, without knowing where levels are stored.
 * The catalog module implements it with Postgres; tests use a fake.
 */
public interface LevelCatalog {
    Level randomLevel(String locale);
}
