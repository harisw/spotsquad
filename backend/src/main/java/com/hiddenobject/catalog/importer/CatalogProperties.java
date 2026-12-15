package com.hiddenobject.catalog.importer;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;

/**
 * Where the importer reads bundles and publishes scenes. R2 credentials are not here: they come from
 * the R2_ACCESS_KEY_ID and R2_SECRET_ACCESS_KEY environment variables, never from a file.
 *
 * @param importFrom a folder of bundles, or {@code r2://<bucket>}. Set, it runs the import job.
 */
@ConfigurationProperties(prefix = "catalog")
record CatalogProperties(@Nullable String importFrom, Scenes scenes, R2 r2) {

    enum SceneStoreKind { LOCAL, R2 }

    /**
     * @param dir     a String, not a Path: in a running web server Spring would resolve a Path through
     *                Tomcat's resource loader, which refuses the ".." in the default ../frontend/public/levels
     * @param baseUrl what {@code image_url} starts with: no trailing slash
     */
    record Scenes(SceneStoreKind store, String dir, String bucket, String baseUrl) {}

    record R2(URI endpoint) {}
}
