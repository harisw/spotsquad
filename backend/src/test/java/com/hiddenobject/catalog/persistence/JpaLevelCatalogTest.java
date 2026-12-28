package com.hiddenobject.catalog.persistence;

import com.hiddenobject.TestcontainersConfiguration;
import com.hiddenobject.game.domain.DailySummary;
import com.hiddenobject.game.domain.Difficulty;
import com.hiddenobject.game.domain.Ellipse;
import com.hiddenobject.game.domain.HiddenObject;
import com.hiddenobject.game.domain.Level;
import com.hiddenobject.game.domain.Point;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional // rolls the level below back after each test
@Import(TestcontainersConfiguration.class) // a real Postgres in a container
class JpaLevelCatalogTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 16);

    @Autowired
    JpaLevelCatalog catalog;

    @Autowired
    JdbcClient jdbc;

    /** The migrations ship no level, only the object dictionary: ladder and glasses come from V3. */
    @BeforeEach
    void insertALevel() {
        jdbc.sql("""
                insert into levels (slug, image_url, width, height, difficulty)
                values ('test-level', '/levels/test.png', 1600, 1070, 2)
                """).update();
        jdbc.sql("""
                insert into level_objects (level_id, object_id, shape, x, y, w, h)
                select l.id, o.id, v.shape, v.x, v.y, v.w, v.h
                from levels l
                         cross join (values ('ladder',  'RECT',    0.6875, 0.7897, 0.0631, 0.1551),
                                            ('glasses', 'ELLIPSE', 0.8906, 0.7458, 0.0338, 0.0308)) as v (slug, shape, x, y, w, h)
                         join objects o on o.slug = v.slug
                where l.slug = 'test-level'
                """).update();
    }

    @Test
    void loadsALevelWithEnglishNames() {
        Level level = catalog.findRandomLevel(new Difficulty(2), TODAY, "en").orElseThrow();

        assertThat(level.imageUrl()).isEqualTo("/levels/test.png");
        assertThat(level.width()).isEqualTo(1600);
        assertThat(level.height()).isEqualTo(1070);
        assertThat(level.objects()).extracting(HiddenObject::name).containsExactlyInAnyOrder("Ladder", "Glasses");
    }

    @Test
    void anObjectHasItsMeaningIfThereIsOne() {
        jdbc.sql("delete from object_meanings where slug = 'glasses'").update();

        Level level = catalog.findRandomLevel(new Difficulty(2), TODAY, "en").orElseThrow();

        assertThat(level.objects()).extracting(HiddenObject::meaning)
                .containsExactlyInAnyOrder("Two long poles joined by steps, for climbing up and down.", null);
    }

    @Test
    void aSecondReportOfTheSamePlayerReplacesTheFirst() {
        long levelId = jdbc.sql("select id from levels where slug = 'test-level'").query(Long.class).single();

        assertThat(catalog.report(levelId, "ann", "too dark")).isTrue();
        assertThat(catalog.report(levelId, "ann", "two ladders")).isTrue();
        assertThat(catalog.report(levelId, "bob", "no glasses")).isTrue();
        assertThat(catalog.report(-1, "ann", "no such level")).isFalse();

        assertThat(jdbc.sql("select reason from level_reports").query(String.class).list())
                .containsExactlyInAnyOrder("two ladders", "no glasses");
    }

    @Test
    void readsEachRegionWithItsShape() {
        Level level = catalog.findRandomLevel(new Difficulty(2), TODAY, "en").orElseThrow();

        HiddenObject glasses = level.objects().stream().filter(o -> o.slug().equals("glasses")).findFirst().orElseThrow();
        assertThat(glasses.region()).isInstanceOf(Ellipse.class);
        assertThat(glasses.region().contains(new Point(0.9075, 0.7612))).isTrue(); // the centre of the lenses
    }

    @Test
    void fallsBackToEnglishWhenALanguageIsMissing() {
        Level level = catalog.findRandomLevel(new Difficulty(2), TODAY, "de").orElseThrow();

        assertThat(level.objects()).extracting(HiddenObject::name).contains("Ladder");
    }

    @Test
    void findsNothingForADifficultyWithoutLevels() {
        assertThat(catalog.findRandomLevel(new Difficulty(3), TODAY, "en")).isEmpty();
    }

    @Test
    void aDailyIsKeptOutOfTheRandomPoolForItsWeek() {
        Difficulty normal = new Difficulty(2);

        feature(TODAY.plusDays(1)); // tomorrow's: a secret until then
        assertThat(catalog.findRandomLevel(normal, TODAY, "en")).isEmpty();
        feature(TODAY.minusDays(6)); // the last day of its week
        assertThat(catalog.findRandomLevel(normal, TODAY, "en")).isEmpty();
        feature(TODAY.minusDays(7));
        assertThat(catalog.findRandomLevel(normal, TODAY, "en")).isPresent();
    }

    @Test
    void listsTheDailiesOfTheWeekWithTheirTheme() {
        feature(TODAY.plusDays(1));
        assertThat(catalog.findDailiesOfWeek(TODAY)).isEmpty();
        feature(TODAY.minusDays(7));
        assertThat(catalog.findDailiesOfWeek(TODAY)).isEmpty();

        jdbc.sql("update levels set manifest = '{\"theme\": \"market\"}' where slug = 'test-level'").update();
        feature(TODAY.minusDays(6));
        assertThat(catalog.findDailiesOfWeek(TODAY))
                .containsExactly(new DailySummary(TODAY.minusDays(6), new Difficulty(2), "market"));
    }

    @Test
    void loadsTheDailyOfADay() {
        feature(TODAY);

        assertThat(catalog.findDailyLevel(TODAY, "en").orElseThrow().imageUrl()).isEqualTo("/levels/test.png");
        assertThat(catalog.findDailyLevel(TODAY.minusDays(1), "en")).isEmpty();
    }

    private void feature(LocalDate date) {
        jdbc.sql("update levels set featured_on = :date where slug = 'test-level'").param("date", date).update();
    }
}
