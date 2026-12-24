package com.hiddenobject.catalog.importer;

import com.hiddenobject.game.domain.Difficulty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.hiddenobject.catalog.importer.LevelBundle.*;

/** Imports approved level bundles. Importing the same bundle twice leaves the same rows. */
@Service
public class LevelImporter {
    private static final Logger log = LoggerFactory.getLogger(LevelImporter.class);

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final SceneStore scenes;
    private final TransactionTemplate transaction;

    LevelImporter(JdbcClient jdbc, JsonMapper json, SceneStore scenes, TransactionTemplate transaction) {
        this.jdbc = jdbc;
        this.json = json;
        this.scenes = scenes;
        this.transaction = transaction;
    }

    /** Refuses a bundle that can't be imported, or that is another level than expected. Changes nothing. */
    public void checkBundle(String level, BundleFiles files) throws IOException {
        Manifest manifest = json.readValue(files.manifest(), Manifest.class);
        require(manifest.level().equals(level), "the manifest is for " + manifest.level());
        checkRules(manifest, json.readValue(files.answer(), Answer.class), files.scene());
    }

    public void importBundle(BundleFiles files) throws IOException {
        String manifestJson = new String(files.manifest(), StandardCharsets.UTF_8);
        Manifest manifest = json.readValue(manifestJson, Manifest.class);
        Answer answer = json.readValue(files.answer(), Answer.class);
        checkRules(manifest, answer, files.scene());

        // With the hash in its name, a new picture never hides behind a cached old one.
        String fileName = manifest.level() + "-" + manifest.image().sha256().substring(0, 8) + ".png";
        // Before the transaction, because an upload can't roll back.
        String imageUrl = scenes.publish(fileName, files.scene());

        transaction.executeWithoutResult(status -> {
            long levelId = upsertLevel(manifest, manifestJson, imageUrl);
            replacePlacements(levelId, manifest.objects(), answer.placements());
        });
        log.info("Imported level {} with {} objects, scene at {}", manifest.level(), manifest.objects().size(), imageUrl);
    }

    private long upsertLevel(Manifest manifest, String manifestJson, String imageUrl) {
        return jdbc.sql("""
                        insert into levels (slug, image_url, width, height, difficulty, image_sha256, manifest)
                        values (:slug, :url, :width, :height, :difficulty, :sha, cast(:manifest as jsonb))
                        on conflict (slug) do update
                            set image_url = excluded.image_url, width = excluded.width,
                                height = excluded.height, difficulty = excluded.difficulty,
                                image_sha256 = excluded.image_sha256,
                                manifest = excluded.manifest
                        returning id
                        """)
                .param("slug", manifest.level())
                .param("url", imageUrl)
                .param("width", manifest.image().width())
                .param("height", manifest.image().height())
                .param("difficulty", manifest.difficulty())
                .param("sha", manifest.image().sha256())
                .param("manifest", manifestJson)
                .query(Long.class).single();
    }

    private void replacePlacements(long levelId, List<HiddenObject> objects, List<Placement> placements) {
        jdbc.sql("delete from level_objects where level_id = :id").param("id", levelId).update();
        Map<String, Placement> placementBySlug = placements.stream()
                .collect(Collectors.toMap(Placement::slug, Function.identity()));
        for (HiddenObject object : objects) {
            Region region = placementBySlug.get(object.slug()).region();
            jdbc.sql("""
                            insert into level_objects (level_id, object_id, shape, x, y, w, h)
                            values (:level, :object, :shape, :x, :y, :w, :h)
                            """)
                    .param("level", levelId).param("object", upsertObject(object))
                    .param("shape", region.shape())
                    .param("x", region.x()).param("y", region.y())
                    .param("w", region.w()).param("h", region.h())
                    .update();
        }
    }

    private long upsertObject(HiddenObject object) {
        // The object dictionary is shared by every level: the first prompt label stays.
        // "set slug = excluded.slug" changes nothing; it's there so RETURNING gives the id.
        long id = jdbc.sql("""
                        insert into objects (slug, prompt_label) values (:slug, :label)
                        on conflict (slug) do update set slug = excluded.slug
                        returning id
                        """)
                .param("slug", object.slug()).param("label", object.promptLabel())
                .query(Long.class).single();
        object.names().forEach((locale, name) -> jdbc.sql("""
                        insert into object_names (object_id, locale, name) values (:id, :locale, :name)
                        on conflict (object_id, locale) do update set name = excluded.name
                        """)
                .param("id", id).param("locale", locale).param("name", name)
                .update());
        return id;
    }

    /** The same rules as the pipeline's read_bundle. */
    private static void checkRules(Manifest manifest, Answer answer, byte[] scene) throws IOException {
        require(manifest.schemaVersion() == 1 && answer.schemaVersion() == 1, "schema version must be 1");
        require(manifest.level().equals(answer.level()), "manifest and answer describe different levels");
        require(manifest.difficulty() >= Difficulty.EASIEST && manifest.difficulty() <= Difficulty.HARDEST,
                "difficulty must be between " + Difficulty.EASIEST + " and " + Difficulty.HARDEST);
        Set<String> listedSlugs = manifest.objects().stream().map(HiddenObject::slug).collect(Collectors.toSet());
        Set<String> placedSlugs = answer.placements().stream().map(Placement::slug).collect(Collectors.toSet());
        require(listedSlugs.equals(placedSlugs) && placedSlugs.size() == answer.placements().size(),
                "every object needs exactly one placement");
        require(manifest.objects().stream().allMatch(object -> object.names().containsKey("en")),
                "every object needs an English name");
        require(sha256(scene).equals(manifest.image().sha256()), "scene.png does not match its checksum");
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(scene));
        require(image != null && image.getWidth() == manifest.image().width()
                && image.getHeight() == manifest.image().height(), "scene.png size does not match the manifest");
        for (Placement placement : answer.placements()) {
            Region region = placement.region();
            boolean knownShape = Set.of("RECT", "ELLIPSE").contains(region.shape());
            require(knownShape && isInsideImage(region), "region of " + placement.slug() + " is not inside the image");
        }
    }

    private static boolean isInsideImage(Region region) {
        return region.x() >= 0 && region.y() >= 0 && region.w() > 0 && region.h() > 0
                && region.x() + region.w() <= 1 && region.y() + region.h() <= 1;
    }

    private static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every JDK ships SHA-256", e);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new InvalidBundleException(message);
    }
}
