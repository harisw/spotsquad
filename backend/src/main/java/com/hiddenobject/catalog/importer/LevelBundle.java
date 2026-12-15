package com.hiddenobject.catalog.importer;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/** The parts of bundle schema v1 the importer reads. Unknown fields are ignored on purpose. */
final class LevelBundle {
    private LevelBundle() {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Manifest(int schemaVersion, String level, @Nullable Integer difficulty, SceneImage image,
                    List<HiddenObject> objects) {
        private static final int DEFAULT_DIFFICULTY = 2; // the contract's default, for bundles older than the field

        Manifest {
            if (difficulty == null) difficulty = DEFAULT_DIFFICULTY;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SceneImage(int width, int height, String sha256) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record HiddenObject(String slug, String promptLabel, Map<String, String> names) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Answer(int schemaVersion, String level, List<Placement> placements) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Placement(String slug, Region region) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Region(String shape, double x, double y, double w, double h) {}
}
