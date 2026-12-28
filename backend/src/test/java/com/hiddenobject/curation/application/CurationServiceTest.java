package com.hiddenobject.curation.application;

import com.hiddenobject.TestcontainersConfiguration;
import com.hiddenobject.curation.application.RunReview.State;
import com.hiddenobject.game.application.LevelCatalog;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MinIOContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Approving and rejecting, with real buckets (MinIO) and the real importer. The draft is the shared fixture bundle. */
@SpringBootTest(properties = {"catalog.scenes.dir=build/test-scenes", "curation.drafts-bucket=drafts", "curation.bundles-bucket=bundles"})
@Import(TestcontainersConfiguration.class)
class CurationServiceTest {
    private static final Path FIXTURE = Path.of("../contracts/level-bundle/v1/fixtures/city-market");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 19);
    private static final String RUN = Run.dailyId(DAY);
    private static final String LEVEL = "city-market";
    // See R2StoresTest for why this image.
    private static final MinIOContainer MINIO = new MinIOContainer(
            DockerImageName.parse("cgr.dev/chainguard/minio:latest").asCompatibleSubstituteFor("minio/minio"));

    @Autowired CurationService curation;
    @Autowired Drafts drafts;
    @Autowired LevelCatalog catalog;
    @Autowired JdbcClient jdbc;
    @Autowired S3Client s3;

    @DynamicPropertySource
    static void r2(DynamicPropertyRegistry properties) {
        MINIO.start();
        properties.add("catalog.r2.endpoint", MINIO::getS3URL);
        properties.add("R2_ACCESS_KEY_ID", MINIO::getUserName);
        properties.add("R2_SECRET_ACCESS_KEY", MINIO::getPassword);
    }

    @BeforeAll
    static void createBuckets(@Autowired S3Client s3) {
        s3.createBucket(request -> request.bucket("drafts"));
        s3.createBucket(request -> request.bucket("bundles"));
    }

    @AfterAll
    static void stop() {
        MINIO.stop();
    }

    @BeforeEach
    void aFinishedDailyRunWithOneDraft() throws IOException {
        jdbc.sql("delete from levels").update();
        for (String bucket : List.of("drafts", "bundles")) {
            keys(bucket).forEach(key -> s3.deleteObject(request -> request.bucket(bucket).key(key)));
        }
        put(RUN + "/run.json", """
                {"runId": "%s", "status": "RUN_STATUS_SUCCEEDED", "theme": "market", "difficulty": 2, "seed": "7",
                 "levels": [{"name": "%s", "status": "LEVEL_STATUS_BUILT"}],
                 "createdAt": "2026-12-16T03:00:00Z", "aFieldFromTheFuture": true}
                """.formatted(RUN, LEVEL).getBytes(StandardCharsets.UTF_8));
        for (String file : List.of("scene.png", "answer.json", "manifest.json")) {
            put(draft(file), Files.readAllBytes(FIXTURE.resolve(file)));
        }
        put(draft("preview.png"), new byte[]{1});
    }

    @Test
    void approvingMakesTheLevelTheDailyAndRemovesTheDraft() {
        assertThat(state()).isEqualTo(State.WAITING);

        assertThat(curation.approve(RUN, LEVEL)).isEqualTo(new ApproveResult.Approved(Optional.of(DAY), true));

        assertThat(catalog.findDailyLevel(DAY, "en")).hasValueSatisfying(level -> assertThat(level.objects()).hasSize(8));
        assertThat(keys("bundles")).containsExactlyInAnyOrder(
                "city-market/scene.png", "city-market/answer.json", "city-market/manifest.json");
        assertThat(keys("drafts")).containsExactly(RUN + "/run.json"); // the run is still there to look at
        assertThat(state()).isEqualTo(State.APPROVED);
    }

    @Test
    void approvingTwiceIsHarmless() {
        curation.approve(RUN, LEVEL);
        assertThat(curation.approve(RUN, LEVEL)).isEqualTo(new ApproveResult.Approved(Optional.of(DAY), true));
        assertThat(jdbc.sql("select count(*) from levels").query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void aSecondClickFinishesACleanupThatFailed() throws IOException {
        curation.approve(RUN, LEVEL);
        for (String file : List.of("scene.png", "answer.json", "manifest.json")) { // as if the delete had failed
            put(draft(file), Files.readAllBytes(FIXTURE.resolve(file)));
        }
        assertThat(state()).isEqualTo(State.APPROVED_DRAFT_LEFT);

        curation.approve(RUN, LEVEL);
        assertThat(state()).isEqualTo(State.APPROVED);
    }

    @Test
    void importsApprovedLevelsTheGameDoesNotHave() throws IOException {
        for (String file : List.of("scene.png", "answer.json", "manifest.json")) {
            byte[] content = Files.readAllBytes(FIXTURE.resolve(file));
            s3.putObject(request -> request.bucket("bundles").key(LEVEL + "/" + file), RequestBody.fromBytes(content));
            s3.putObject(request -> request.bucket("bundles").key("renamed/" + file), RequestBody.fromBytes(content));
        }
        assertThat(curation.findNotImported()).containsExactly(LEVEL, "renamed");

        assertThat(curation.importApproved(List.of(LEVEL, "renamed", "nowhere"))).isEqualTo(
                new ImportResult(List.of(LEVEL), List.of("renamed: the manifest is for " + LEVEL)));
        assertThat(curation.findNotImported()).containsExactly("renamed");
        assertThat(jdbc.sql("select slug from levels").query(String.class).list()).containsExactly(LEVEL);
    }

    @Test
    void aDeletedLevelCanNotBeImportedAgain() {
        curation.approve(RUN, LEVEL);
        jdbc.sql("insert into levels (slug, image_url, width, height) values ('other', '/x.png', 1, 1)").update();
        jdbc.sql("insert into level_reports (level_id, player_id, reason) select id, 'ann', 'too dark' from levels").update();

        assertThat(curation.deleteLevels(List.of(LEVEL, "nowhere"))).containsExactly(LEVEL);

        assertThat(jdbc.sql("select slug from levels").query(String.class).list()).containsExactly("other");
        assertThat(keys("bundles")).isEmpty();
        assertThat(curation.findNotImported()).isEmpty();
    }

    @Test
    void aFailedImportLeavesTheDraftAlone() {
        put(draft("scene.png"), new byte[]{1, 2, 3});
        assertThat(curation.approve(RUN, LEVEL)).isInstanceOf(ApproveResult.Invalid.class);
        assertThat(state()).isEqualTo(State.WAITING);
        assertThat(keys("drafts")).hasSize(5);
        assertThat(keys("bundles")).isEmpty();
    }

    @Test
    void aDayKeepsItsFirstPuzzle() {
        jdbc.sql("insert into levels (slug, image_url, width, height, featured_on) values ('first', '/x.png', 1, 1, :day)")
                .param("day", DAY).update();
        assertThat(curation.approve(RUN, LEVEL)).isEqualTo(new ApproveResult.Approved(Optional.empty(), true));
    }

    @Test
    void rejectingRemovesOnlyTheDraft() {
        curation.reject(RUN, LEVEL);
        assertThat(keys("drafts")).containsExactly(RUN + "/run.json");
        assertThat(state()).isEqualTo(State.REJECTED);
        assertThat(curation.approve(RUN, LEVEL)).isEqualTo(new ApproveResult.NotFound());
    }

    @Test
    void findsThePicturesOfARejectedLevel() {
        curation.reject(RUN, LEVEL); // no draft, as when the pipeline rejects it
        put(draft("rejected-1.png"), new byte[]{1});
        put(draft("rejected-2.png"), new byte[]{2});

        var level = curation.findRun(RUN).orElseThrow().levels().getFirst();
        assertThat(level.rejectedPictures()).isEqualTo(2);
        assertThat(level.state()).isNotEqualTo(State.WAITING);
        assertThat(drafts.findRejectedPicture(RUN, LEVEL, 2)).hasValue(new byte[]{2});
        assertThat(drafts.findRejectedPicture(RUN, LEVEL, 3)).isEmpty();
    }

    @Test
    void theReviewPageGetsItsDetails() {
        assertThat(drafts.findManifest(RUN, LEVEL)).hasValueSatisfying(manifest -> {
            assertThat(manifest.objects()).hasSize(8);
            assertThat(manifest.provenance().steps()).isNotNull();
        });
        assertThat(drafts.findPreview(RUN, LEVEL)).hasValue(new byte[]{1});
        assertThat(drafts.findPreview(RUN, "nothing")).isEmpty();
        assertThat(curation.findRun("manual-1")).isEmpty();
    }

    @Test
    void readsASeedThatIsTooBigForALong() throws IOException {
        String manifest = Files.readString(FIXTURE.resolve("manifest.json"))
                .replaceFirst("\"seed\": *\\d+", "\"seed\": 12809902078934593399");
        put(draft("manifest.json"), manifest.getBytes(StandardCharsets.UTF_8));
        assertThat(drafts.findManifest(RUN, LEVEL)).hasValueSatisfying(
                found -> assertThat(found.provenance().seed()).isEqualTo("12809902078934593399"));
    }

    private State state() {
        return curation.findRuns().getFirst().levels().getFirst().state();
    }

    private static String draft(String file) {
        return RUN + "/" + LEVEL + "/" + file;
    }

    private void put(String key, byte[] content) {
        s3.putObject(request -> request.bucket("drafts").key(key), RequestBody.fromBytes(content));
    }

    private List<String> keys(String bucket) {
        return s3.listObjectsV2(request -> request.bucket(bucket)).contents().stream().map(S3Object::key).toList();
    }
}
