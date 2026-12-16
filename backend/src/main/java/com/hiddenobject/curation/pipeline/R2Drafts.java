package com.hiddenobject.curation.pipeline;

import com.hiddenobject.catalog.importer.BundleFiles;
import com.hiddenobject.curation.application.DraftManifest;
import com.hiddenobject.curation.application.Drafts;
import org.springframework.beans.factory.ObjectProvider;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Object;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** {@code <run>/run.json} and {@code <run>/<level>/}, as the pipeline writes them (pipeline/README.md, "The service"). */
class R2Drafts implements Drafts {
    private static final String RUN = "/run.json";
    private static final String MANIFEST = "manifest.json";

    private final ObjectProvider<S3Client> r2; // asked for on first use: the game starts without R2 credentials
    private final JsonMapper json;
    private final String drafts;
    private final String bundles;

    R2Drafts(ObjectProvider<S3Client> r2, JsonMapper json, String drafts, String bundles) {
        this.r2 = r2;
        this.json = json;
        this.drafts = drafts;
        this.bundles = bundles;
    }

    @Override
    public List<SavedRun> runs() {
        Set<String> keys = keys(drafts, "");
        return keys.stream()
                .filter(key -> key.endsWith(RUN))
                .map(key -> key.substring(0, key.length() - RUN.length()))
                .flatMap(runId -> saved(runId, keys).stream())
                .sorted(Comparator.comparing((SavedRun saved) -> saved.run().createdAt()).reversed())
                .toList();
    }

    @Override
    public Optional<SavedRun> run(String runId) {
        return saved(runId, keys(drafts, runId + "/"));
    }

    private Optional<SavedRun> saved(String runId, Set<String> keys) {
        return get(drafts, runId + RUN).map(file -> {
            var run = RunMapper.fromJson(new String(file, StandardCharsets.UTF_8));
            // The manifest is written last and deleted last: with one, the draft counts as there.
            Set<String> waiting = run.levels().stream()
                    .map(level -> level.name())
                    .filter(level -> keys.contains(key(runId, level, MANIFEST)))
                    .collect(Collectors.toSet());
            return new SavedRun(run, waiting);
        });
    }

    @Override
    public Optional<DraftManifest> manifest(String runId, String level) {
        return get(drafts, key(runId, level, MANIFEST)).map(file -> json.readValue(file, DraftManifest.class));
    }

    @Override
    public Optional<byte[]> preview(String runId, String level) {
        return get(drafts, key(runId, level, "preview.png"));
    }

    @Override
    public Optional<BundleFiles> bundle(String runId, String level) {
        return bundleIn(drafts, runId + "/" + level);
    }

    @Override
    public Set<String> approved() {
        return keys(bundles, "").stream()
                .filter(key -> key.endsWith("/" + MANIFEST)) // written last: with one, the bundle is complete
                .map(key -> key.substring(0, key.length() - MANIFEST.length() - 1))
                .collect(Collectors.toSet());
    }

    @Override
    public Optional<BundleFiles> approvedBundle(String level) {
        return bundleIn(bundles, level);
    }

    private Optional<BundleFiles> bundleIn(String bucket, String folder) {
        return get(bucket, folder + "/" + MANIFEST).flatMap(manifest ->
                get(bucket, folder + "/answer.json").flatMap(answer ->
                        get(bucket, folder + "/scene.png").map(scene -> new BundleFiles(manifest, answer, scene))));
    }

    @Override
    public void copyToApproved(String runId, String level) {
        for (String file : List.of("scene.png", "answer.json", MANIFEST)) { // the manifest last, like the pipeline
            r2.getObject().copyObject(copy -> copy
                    .sourceBucket(drafts).sourceKey(key(runId, level, file))
                    .destinationBucket(bundles).destinationKey(level + "/" + file));
        }
    }

    @Override
    public void delete(String runId, String level) {
        for (String file : List.of("preview.png", "scene.png", "answer.json", MANIFEST)) {
            r2.getObject().deleteObject(delete -> delete.bucket(drafts).key(key(runId, level, file)));
        }
    }

    private Set<String> keys(String bucket, String prefix) {
        return r2.getObject().listObjectsV2Paginator(list -> list.bucket(bucket).prefix(prefix)).contents().stream()
                .map(S3Object::key)
                .collect(Collectors.toSet());
    }

    private Optional<byte[]> get(String bucket, String key) {
        try {
            return Optional.of(r2.getObject().getObjectAsBytes(get -> get.bucket(bucket).key(key)).asByteArray());
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        }
    }

    private static String key(String runId, String level, String file) {
        return runId + "/" + level + "/" + file;
    }
}
