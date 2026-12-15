package com.hiddenobject.game.application;

import com.hiddenobject.game.domain.Difficulty;
import com.hiddenobject.game.domain.Level;

import java.util.Optional;

/**
 * Port: the game asks for a level, without knowing where levels are stored.
 * The catalog module implements it with Postgres; tests use a fake.
 */
public interface LevelCatalog {
    /** Empty when there is no level of that difficulty. */
    Optional<Level> randomLevel(Difficulty difficulty, String locale);
}
