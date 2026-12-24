package com.hiddenobject.catalog.importer;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;

/** @param importFrom a folder of bundles, or {@code r2://<bucket>}. When set, the application only imports. */
@ConfigurationProperties(prefix = "catalog")
record CatalogProperties(@Nullable String importFrom, Scenes scenes, R2 r2) {

    enum SceneStoreKind { LOCAL, R2 }

    /**
     * @param dir     not a Path, because Spring refuses the ".." of the default folder in one
     * @param baseUrl without a trailing slash
     */
    record Scenes(SceneStoreKind store, String dir, String bucket, String baseUrl) {}

    record R2(URI endpoint) {}
}
