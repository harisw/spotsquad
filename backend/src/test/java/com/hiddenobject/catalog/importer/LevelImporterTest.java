package com.hiddenobject.catalog.importer;

import com.hiddenobject.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// Its own scene folder makes this a separate Spring context, with its own Postgres: the imports
// here don't change the level the other database tests read.
@SpringBootTest(properties = "catalog.scenes.dir=build/test-scenes")
@Import(TestcontainersConfiguration.class)
class LevelImporterTest {
    // The bundle the pipeline's contract test reads too: change the contract on one side only and one fails.
    private static final FolderBundleSource FIXTURES = new FolderBundleSource(Path.of("../contracts/level-bundle/v1/fixtures"));
    private static final String SCENE = "city-market-f74791d3.png"; // <level>-<first 8 hex of sha256>

    @Autowired
    LevelImporter importer;

    @Autowired
    JdbcClient jdbc;

    @Test
    void importsTheSharedFixtureAndCanDoItTwice() throws IOException {
        importer.importBundle(FIXTURES.read("city-market"));
        importer.importBundle(FIXTURES.read("city-market"));

        var placed = jdbc.sql("""
                        select o.slug || ':' || lo.shape from level_objects lo
                        join objects o on o.id = lo.object_id
                        join levels l on l.id = lo.level_id
                        where l.slug = 'city-market'
                        """)
                .query(String.class).list();
        assertThat(placed).hasSize(8).contains("glasses:ELLIPSE", "guitar:RECT");
        assertThat(jdbc.sql("select image_url from levels where slug = 'city-market'").query(String.class).single())
                .isEqualTo("/levels/" + SCENE);
        assertThat(Path.of("build/test-scenes", SCENE)).exists();
        assertThat(difficultyOfCityMarket()).isEqualTo(2); // the fixture is older than the field
    }

    @Test
    void importsTheDifficulty() throws IOException {
        importer.importBundle(cityMarketWithDifficulty(3));
        assertThat(difficultyOfCityMarket()).isEqualTo(3);
    }

    @Test
    void refusesADifficultyTheGameDoesNotKnow() {
        assertThatThrownBy(() -> importer.importBundle(cityMarketWithDifficulty(4)))
                .isInstanceOf(InvalidBundleException.class)
                .hasMessageContaining("difficulty");
    }

    private static BundleFiles cityMarketWithDifficulty(int difficulty) throws IOException {
        BundleFiles fixture = FIXTURES.read("city-market");
        String manifest = new String(fixture.manifest(), StandardCharsets.UTF_8)
                .replaceFirst("\\{", "{\"difficulty\": " + difficulty + ",");
        return new BundleFiles(manifest.getBytes(StandardCharsets.UTF_8), fixture.answer(), fixture.scene());
    }

    private int difficultyOfCityMarket() {
        return jdbc.sql("select difficulty from levels where slug = 'city-market'").query(Integer.class).single();
    }

    @Test
    void refusesABundleWhosePictureWasSwappedBeforePublishingAnything() throws IOException {
        BundleFiles fixture = FIXTURES.read("city-market");
        BundleFiles swapped = new BundleFiles(fixture.manifest(), fixture.answer(), new byte[]{1, 2, 3});

        assertThatThrownBy(() -> importer.importBundle(swapped))
                .isInstanceOf(InvalidBundleException.class)
                .hasMessageContaining("checksum");
    }

    @Test
    void listsOnlyCompleteBundles() throws IOException {
        assertThat(FIXTURES.findLevels()).containsExactly("city-market");
    }
}
