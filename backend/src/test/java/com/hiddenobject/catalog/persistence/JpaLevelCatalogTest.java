package com.hiddenobject.catalog.persistence;

import com.hiddenobject.TestcontainersConfiguration;
import com.hiddenobject.game.domain.Ellipse;
import com.hiddenobject.game.domain.HiddenObject;
import com.hiddenobject.game.domain.Level;
import com.hiddenobject.game.domain.Point;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Import(TestcontainersConfiguration.class) // a real Postgres in a container
class JpaLevelCatalogTest {

    @Autowired
    JpaLevelCatalog catalog;

    @Test
    void loadsTheSeededLevelWithEnglishNames() {
        Level level = catalog.randomLevel("en");

        assertThat(level.imageUrl()).isEqualTo("/levels/city.png");
        assertThat(level.width()).isEqualTo(1600);
        assertThat(level.height()).isEqualTo(1070);
        assertThat(level.objects()).hasSize(8)
                .extracting(HiddenObject::name)
                .contains("Ladder", "Watering can");
    }

    @Test
    void readsEachRegionWithItsShape() {
        Level level = catalog.randomLevel("en");

        HiddenObject glasses = level.objects().stream().filter(o -> o.slug().equals("glasses")).findFirst().orElseThrow();
        assertThat(glasses.region()).isInstanceOf(Ellipse.class);
        assertThat(glasses.region().contains(new Point(0.9075, 0.7612))).isTrue(); // the centre of the lenses
    }

    @Test
    void fallsBackToEnglishWhenALanguageIsMissing() {
        Level level = catalog.randomLevel("de");

        assertThat(level.objects()).extracting(HiddenObject::name).contains("Ladder");
    }
}