package com.hiddenobject.catalog.importer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MinIOContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** The R2 path, against MinIO: it speaks the same S3 API, so the client and both stores run for real. */
class R2StoresTest {
    private static final Path FIXTURE = Path.of("../contracts/level-bundle/v1/fixtures/city-market");
    // MinIO stopped publishing its community images (Docker Hub and quay.io) in 2025.
    // Chainguard still builds MinIO from source and runs it the same way.
    private static final MinIOContainer MINIO = new MinIOContainer(
            DockerImageName.parse("cgr.dev/chainguard/minio:latest").asCompatibleSubstituteFor("minio/minio"));
    private static S3Client s3;

    @BeforeAll
    static void start() {
        MINIO.start();
        s3 = R2Client.create(URI.create(MINIO.getS3URL()), MINIO.getUserName(), MINIO.getPassword());
        s3.createBucket(request -> request.bucket("bundles"));
        s3.createBucket(request -> request.bucket("scenes"));
    }

    @AfterAll
    static void stop() {
        if (s3 != null) s3.close();
        MINIO.stop();
    }

    @Test
    void readsABundleThePipelineUploadedAndPublishesItsScene() throws IOException {
        for (String name : new String[]{"scene.png", "answer.json", "manifest.json"}) {
            s3.putObject(request -> request.bucket("bundles").key("city-market/" + name),
                    RequestBody.fromFile(FIXTURE.resolve(name)));
        }
        s3.putObject(request -> request.bucket("bundles").key("half-uploaded/scene.png"), RequestBody.fromBytes(new byte[]{1}));
        R2BundleSource bundles = new R2BundleSource(s3, "bundles");

        assertThat(bundles.findLevels()).containsExactly("city-market"); // no manifest, not a bundle yet
        BundleFiles files = bundles.read("city-market");
        assertThat(files.scene()).isEqualTo(Files.readAllBytes(FIXTURE.resolve("scene.png")));

        String url = new R2SceneStore(s3, "scenes", "https://pub-example.r2.dev").publish("city-market-f74791d3.png", files.scene());

        assertThat(url).isEqualTo("https://pub-example.r2.dev/city-market-f74791d3.png");
        var published = s3.headObject(request -> request.bucket("scenes").key("city-market-f74791d3.png"));
        assertThat(published.contentType()).isEqualTo("image/png");
    }
}
