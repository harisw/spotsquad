package com.hiddenobject.game.application;

import com.hiddenobject.game.GameProperties;
import com.hiddenobject.game.domain.*;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Plain JUnit: no Spring context, no database. The catalog is a fake that counts its calls. */
class GameServiceTest {
    private static final Level LEVEL = new Level(1, "/levels/test.png", 800, 600, List.of(
            new HiddenObject("car", "Car", new Rect(0.4, 0.4, 0.2, 0.2)),
            new HiddenObject("cup", "Cup", new Rect(0.0, 0.0, 0.1, 0.1))));

    private final MutableClock clock = new MutableClock();
    private final FakeLevelCatalog catalog = new FakeLevelCatalog();
    private final GameService game = new GameService(new RoomRegistry(clock), catalog, new GameProperties(List.of(), "en"), ObservationRegistry.NOOP);

    private Room room;

    @BeforeEach
    void setUp() {
        room = game.createRoom();
        game.join(room, new Player("ann", "Ann")); // first to join is the host
        game.join(room, new Player("bob", "Bob"));
    }

    @Test
    void hostStartsARoundWithALevelFromTheCatalog() {
        StartResult result = game.start(room, "ann");

        assertThat(result).isEqualTo(new StartResult.Started(LEVEL));
        assertThat(catalog.calls).isEqualTo(1);
        assertThat(catalog.lastLocale).isEqualTo("en");
    }

    @Test
    void nonHostCannotStartAndCausesNoCatalogWork() {
        StartResult result = game.start(room, "bob");

        assertThat(result).isInstanceOf(StartResult.NotHost.class);
        assertThat(catalog.calls).isZero();
    }

    @Test
    void clickOnAnObjectFindsIt() {
        game.start(room, "ann");

        ClickOutcome outcome = game.click(room, "bob", new Point(0.5, 0.5));

        assertThat(outcome).isInstanceOf(ClickOutcome.Found.class);
        assertThat(((ClickOutcome.Found) outcome).object().slug()).isEqualTo("car");
    }

    @Test
    void clickOnNothingIsAMiss() {
        game.start(room, "ann");

        assertThat(game.click(room, "bob", new Point(0.9, 0.9))).isInstanceOf(ClickOutcome.Miss.class);
    }

    @Test
    void findingTheLastObjectEndsTheRound() {
        game.start(room, "ann");
        game.click(room, "ann", new Point(0.5, 0.5));

        ClickOutcome outcome = game.click(room, "bob", new Point(0.05, 0.05));

        assertThat(outcome).isInstanceOf(ClickOutcome.RoundOver.class);
        assertThat(((ClickOutcome.RoundOver) outcome).foundCountByPlayer()).isEqualTo(Map.of("ann", 1, "bob", 1));
    }

    @Test
    void whenTheHostLeavesTheNextPlayerBecomesHost() {
        DisconnectResult result = game.leave(room, "ann");

        assertThat(result).isEqualTo(new DisconnectResult(true, "bob"));
        assertThat(game.start(room, "bob")).isInstanceOf(StartResult.Started.class);
    }

    private static final class FakeLevelCatalog implements LevelCatalog {
        int calls;
        String lastLocale;

        @Override
        public Level randomLevel(String locale) {
            calls++;
            lastLocale = locale;
            return LEVEL;
        }
    }
}
