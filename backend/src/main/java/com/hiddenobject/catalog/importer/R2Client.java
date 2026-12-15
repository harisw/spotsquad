package com.hiddenobject.catalog.importer;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;

import java.net.URI;

/** An S3 client for R2, set up the way Cloudflare's AWS SDK for Java v2 example says. */
final class R2Client {
    private R2Client() {}

    static S3Client create(URI endpoint, String accessKeyId, String secretAccessKey) {
        return S3Client.builder()
                .endpointOverride(endpoint)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(accessKeyId, secretAccessKey)))
                .region(Region.of("auto")) // the SDK requires a region; R2 ignores it
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(true)
                        // The SDK signs uploads in chunks by default, and R2 rejects those with a 403.
                        .chunkedEncodingEnabled(false)
                        .build())
                .build();
    }
}
