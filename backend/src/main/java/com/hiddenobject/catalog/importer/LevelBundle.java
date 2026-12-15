package com.hiddenobject.catalog.importer;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Map;

/** The parts of bundle schema v1 the importer reads. Unknown fields are ignored on purpose. */
final class LevelBundle {
    private LevelBundle() {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Manifest(int schemaVersion, String level, SceneImage image, List<HiddenObject> objects) {}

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
