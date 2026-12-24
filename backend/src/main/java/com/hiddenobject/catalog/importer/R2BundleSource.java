package com.hiddenobject.catalog.importer;

import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.util.List;

/** Bundles in the private R2 bucket, as the pipeline's `approve --bundle-store r2` uploads them. */
class R2BundleSource implements BundleSource {
    private static final String MANIFEST = "/manifest.json";

    private final S3Client s3;
    private final String bucket;

    R2BundleSource(S3Client s3, String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
    }

    @Override
    public List<String> findLevels() {
        // The pipeline uploads manifest.json last, so a level with a manifest is complete.
        return s3.listObjectsV2Paginator(request -> request.bucket(bucket)).contents().stream()
                .map(S3Object::key)
                .filter(key -> key.endsWith(MANIFEST))
                .map(key -> key.substring(0, key.length() - MANIFEST.length()))
                .sorted()
                .toList();
    }

    @Override
    public BundleFiles read(String level) {
        return new BundleFiles(get(level + "/manifest.json"), get(level + "/answer.json"), get(level + "/scene.png"));
    }

    private byte[] get(String key) {
        return s3.getObjectAsBytes(request -> request.bucket(bucket).key(key)).asByteArray();
    }
}
