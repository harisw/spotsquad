package com.hiddenobject.curation.application;

import org.jspecify.annotations.Nullable;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;

/** What a reviewer wants to know about a draft: the parts of its manifest.json that the review page shows. */
public record DraftManifest(String level, String theme, List<HiddenObject> objects, Provenance provenance) {

    public record HiddenObject(String slug, String promptLabel, Map<String, String> names) {}

    /** @param seed unsigned, so it can be too big for a long */
    public record Provenance(BigInteger seed, String generator, @Nullable String gitSha, List<Step> steps) {}

    public record Step(String name, String provider, String model, @Nullable String prompt, int attempt, long durationMs) {}
}
