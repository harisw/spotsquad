package com.hiddenobject.catalog.importer;

import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/** Scenes in the public R2 bucket, served to players from its r2.dev domain. */
class R2SceneStore implements SceneStore {
    // The file name carries the picture's hash, so a name never gets a different picture:
    // browsers and CDNs may keep it for good.
    private static final String CACHE_FOREVER = "public, max-age=31536000, immutable";

    private final S3Client s3;
    private final String bucket;
    private final String baseUrl;

    R2SceneStore(S3Client s3, String bucket, String baseUrl) {
        this.s3 = s3;
        this.bucket = bucket;
        this.baseUrl = baseUrl;
    }

    @Override
    public String publish(String fileName, byte[] png) {
        s3.putObject(request -> request.bucket(bucket).key(fileName)
                        .contentType("image/png").cacheControl(CACHE_FOREVER),
                RequestBody.fromBytes(png));
        return baseUrl + "/" + fileName;
    }
}
