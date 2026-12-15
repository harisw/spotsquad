package com.hiddenobject.game.application;

import com.hiddenobject.game.GameProperties;
import com.hiddenobject.game.domain.*;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Plain JUnit: no Spring context, no database. The catalog is a fake that counts its calls. */
class GameServiceTest {
    private static final Difficulty NORMAL = new Difficulty(2);
    private static final Level LEVEL = new Level(1, "/levels/test.png", 800, 600, new Difficulty(2), List.of(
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
        StartResult result = game.start(room, "ann", NORMAL, GameMode.COZY);

        assertThat(result).isEqualTo(new StartResult.Started(LEVEL, GameMode.COZY));
        assertThat(catalog.calls).isEqualTo(1);
        assertThat(catalog.lastLocale).isEqualTo("en");
    }

    @Test
    void nonHostCannotStartAndCausesNoCatalogWork() {
        StartResult result = game.start(room, "bob", NORMAL, GameMode.COZY);

        assertThat(result).isInstanceOf(StartResult.NotHost.class);
        assertThat(catalog.calls).isZero();
    }

    @Test
    void aDifficultyWithoutLevelsStartsNothing() {
        assertThat(game.start(room, "ann", new Difficulty(3), GameMode.COZY)).isInstanceOf(StartResult.NoLevel.class);
        assertThat(room.view().state()).isEqualTo(RoomState.LOBBY);
    }

    @Test
    void anExpiredRoundIsReportedOnce() {
        game.start(room, "ann", NORMAL, GameMode.TIME_ATTACK);
        assertThat(game.endExpiredRounds()).isEmpty();

        clock.advance(Duration.ofMinutes(2));

        assertThat(game.endExpiredRounds()).singleElement()
                .satisfies(ended -> assertThat(ended.room()).isSameAs(room));
        assertThat(game.endExpiredRounds()).isEmpty();
    }

    @Test
    void clickOnAnObjectFindsIt() {
        game.start(room, "ann", NORMAL, GameMode.COZY);

        ClickOutcome outcome = game.click(room, "bob", new Point(0.5, 0.5));

        assertThat(outcome).isInstanceOf(ClickOutcome.Found.class);
        assertThat(((ClickOutcome.Found) outcome).object().slug()).isEqualTo("car");
    }

    @Test
    void clickOnNothingIsAMiss() {
        game.start(room, "ann", NORMAL, GameMode.COZY);

        assertThat(game.click(room, "bob", new Point(0.9, 0.9))).isInstanceOf(ClickOutcome.Miss.class);
    }

    @Test
    void findingTheLastObjectEndsTheRound() {
        game.start(room, "ann", NORMAL, GameMode.COZY);
        game.click(room, "ann", new Point(0.5, 0.5));

        ClickOutcome outcome = game.click(room, "bob", new Point(0.05, 0.05));

        assertThat(outcome).isInstanceOf(ClickOutcome.RoundOver.class);
        assertThat(((ClickOutcome.RoundOver) outcome).result().foundCountByPlayer()).isEqualTo(Map.of("ann", 1, "bob", 1));
    }

    @Test
    void whenTheHostLeavesTheNextPlayerBecomesHost() {
        DisconnectResult result = game.leave(room, "ann");

        assertThat(result).isEqualTo(new DisconnectResult(true, "bob"));
        assertThat(game.start(room, "bob", NORMAL, GameMode.COZY)).isInstanceOf(StartResult.Started.class);
    }

    private static final class FakeLevelCatalog implements LevelCatalog {
        int calls;
        String lastLocale;

        @Override
        public Optional<Level> randomLevel(Difficulty difficulty, String locale) {
            calls++;
            lastLocale = locale;
            return Optional.of(LEVEL).filter(level -> level.difficulty().equals(difficulty));
        }
    }
}
