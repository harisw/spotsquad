package com.hiddenobject.curation.pipeline;

import com.hiddenobject.catalog.importer.BundleFiles;
import com.hiddenobject.curation.application.DraftManifest;
import com.hiddenobject.curation.application.Drafts;
import com.hiddenobject.curation.application.Run;
import org.springframework.beans.factory.ObjectProvider;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Object;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** {@code <run>/run.json} and {@code <run>/<level>/}, as the pipeline writes them (pipeline/README.md, "The service"). */
class R2Drafts implements Drafts {
    private static final String RUN_FILE = "/run.json";
    private static final String MANIFEST = "manifest.json";

    private final ObjectProvider<S3Client> r2; // asked for on first use: the game starts without R2 credentials
    private final JsonMapper json;
    private final String draftsBucket;
    private final String bundlesBucket;

    R2Drafts(ObjectProvider<S3Client> r2, JsonMapper json, String draftsBucket, String bundlesBucket) {
        this.r2 = r2;
        this.json = json;
        this.draftsBucket = draftsBucket;
        this.bundlesBucket = bundlesBucket;
    }

    @Override
    public List<SavedRun> findRuns() {
        Set<String> keys = findKeys(draftsBucket, "");
        return keys.stream()
                .filter(key -> key.endsWith(RUN_FILE))
                .map(key -> key.substring(0, key.length() - RUN_FILE.length()))
                .flatMap(runId -> findSaved(runId, keys).stream())
                .sorted(Comparator.comparing((SavedRun saved) -> saved.run().createdAt()).reversed())
                .toList();
    }

    @Override
    public Optional<SavedRun> findRun(String runId) {
        return findSaved(runId, findKeys(draftsBucket, runId + "/"));
    }

    private Optional<SavedRun> findSaved(String runId, Set<String> keys) {
        return findFile(draftsBucket, runId + RUN_FILE).map(file -> {
            var run = RunMapper.fromJson(new String(file, StandardCharsets.UTF_8));
            // The manifest is written last and deleted last: with one, the draft counts as there.
            Set<String> waitingLevels = run.levels().stream()
                    .map(level -> level.name())
                    .filter(level -> keys.contains(key(runId, level, MANIFEST)))
                    .collect(Collectors.toSet());
            Map<String, Integer> rejectedPictures = run.levels().stream()
                    .collect(Collectors.toMap(Run.Level::name, level -> countRejectedPictures(runId, level.name(), keys)));
            return new SavedRun(run, waitingLevels, rejectedPictures);
        });
    }

    private static int countRejectedPictures(String runId, String level, Set<String> keys) {
        int count = 0;
        while (keys.contains(key(runId, level, rejectedPicture(count + 1)))) count++;
        return count;
    }

    @Override
    public Optional<DraftManifest> findManifest(String runId, String level) {
        return findFile(draftsBucket, key(runId, level, MANIFEST)).map(file -> json.readValue(file, DraftManifest.class));
    }

    @Override
    public Optional<byte[]> findPreview(String runId, String level) {
        return findFile(draftsBucket, key(runId, level, "preview.png"));
    }

    @Override
    public Optional<byte[]> findRejectedPicture(String runId, String level, int number) {
        return findFile(draftsBucket, key(runId, level, rejectedPicture(number)));
    }

    @Override
    public Optional<BundleFiles> findBundle(String runId, String level) {
        return findBundleIn(draftsBucket, runId + "/" + level);
    }

    @Override
    public Set<String> findApproved() {
        return findKeys(bundlesBucket, "").stream()
                .filter(key -> key.endsWith("/" + MANIFEST)) // written last: with one, the bundle is complete
                .map(key -> key.substring(0, key.length() - MANIFEST.length() - 1))
                .collect(Collectors.toSet());
    }

    @Override
    public Optional<BundleFiles> findApprovedBundle(String level) {
        return findBundleIn(bundlesBucket, level);
    }

    private Optional<BundleFiles> findBundleIn(String bucket, String folder) {
        return findFile(bucket, folder + "/" + MANIFEST).flatMap(manifest ->
                findFile(bucket, folder + "/answer.json").flatMap(answer ->
                        findFile(bucket, folder + "/scene.png").map(scene -> new BundleFiles(manifest, answer, scene))));
    }

    @Override
    public void copyToApproved(String runId, String level) {
        for (String file : List.of("scene.png", "answer.json", MANIFEST)) { // the manifest last, like the pipeline
            r2.getObject().copyObject(copy -> copy
                    .sourceBucket(draftsBucket).sourceKey(key(runId, level, file))
                    .destinationBucket(bundlesBucket).destinationKey(level + "/" + file));
        }
    }

    @Override
    public void delete(String runId, String level) {
        for (String file : List.of("preview.png", "scene.png", "answer.json", MANIFEST)) {
            r2.getObject().deleteObject(delete -> delete.bucket(draftsBucket).key(key(runId, level, file)));
        }
    }

    @Override
    public void deleteApproved(String level) {
        for (String file : List.of(MANIFEST, "answer.json", "scene.png")) { // the manifest first: no import finds half a bundle
            r2.getObject().deleteObject(delete -> delete.bucket(bundlesBucket).key(level + "/" + file));
        }
    }

    private Set<String> findKeys(String bucket, String prefix) {
        return r2.getObject().listObjectsV2Paginator(list -> list.bucket(bucket).prefix(prefix)).contents().stream()
                .map(S3Object::key)
                .collect(Collectors.toSet());
    }

    private Optional<byte[]> findFile(String bucket, String key) {
        try {
            return Optional.of(r2.getObject().getObjectAsBytes(get -> get.bucket(bucket).key(key)).asByteArray());
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        }
    }

    private static String rejectedPicture(int number) {
        return "rejected-" + number + ".png";
    }

    private static String key(String runId, String level, String file) {
        return runId + "/" + level + "/" + file;
    }
}
