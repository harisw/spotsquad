package com.hiddenobject.catalog.importer;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import software.amazon.awssdk.services.s3.S3Client;

import java.nio.file.Path;
import java.util.Objects;

/** Picks the stores from configuration. The R2 client is only built when something uses R2. */
@Configuration(proxyBeanMethods = false)
class ImporterConfig {
    private static final String R2_SCHEME = "r2://";

    @Bean
    SceneStore sceneStore(CatalogProperties catalog, ObjectProvider<S3Client> r2) {
        CatalogProperties.Scenes scenes = catalog.scenes();
        return switch (scenes.store()) {
            case LOCAL -> new FolderSceneStore(Path.of(scenes.dir()), scenes.baseUrl());
            case R2 -> new R2SceneStore(r2.getObject(), scenes.bucket(), scenes.baseUrl());
        };
    }

    @Bean
    @ConditionalOnProperty("catalog.import-from")
    BundleSource bundleSource(CatalogProperties catalog, ObjectProvider<S3Client> r2) {
        String from = Objects.requireNonNull(catalog.importFrom());
        if (from.startsWith(R2_SCHEME)) {
            return new R2BundleSource(r2.getObject(), from.substring(R2_SCHEME.length()));
        }
        return new FolderBundleSource(Path.of(from));
    }

    @Bean
    @Lazy
    S3Client r2Client(CatalogProperties catalog,
                      @Value("${R2_ACCESS_KEY_ID}") String accessKeyId,
                      @Value("${R2_SECRET_ACCESS_KEY}") String secretAccessKey) {
        return R2Client.create(catalog.r2().endpoint(), accessKeyId, secretAccessKey);
    }
}
