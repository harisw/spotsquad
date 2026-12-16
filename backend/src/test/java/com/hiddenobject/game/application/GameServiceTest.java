package com.hiddenobject.game.application;

import com.hiddenobject.game.GameProperties;
import com.hiddenobject.game.domain.*;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Plain JUnit: no Spring context, no database. The catalog is a fake that counts its calls. */
class GameServiceTest {
    private static final LevelChoice NORMAL = new LevelChoice.Random(new Difficulty(2));
    private static final LocalDate TODAY = LocalDate.of(2026, 1, 1); // where MutableClock starts
    private static final Level LEVEL = new Level(1, "/levels/test.png", 800, 600, new Difficulty(2), List.of(
            new HiddenObject("car", "Car", new Rect(0.4, 0.4, 0.2, 0.2)),
            new HiddenObject("cup", "Cup", new Rect(0.0, 0.0, 0.1, 0.1))));

    private final MutableClock clock = new MutableClock();
    private final FakeLevelCatalog catalog = new FakeLevelCatalog();
    private final GameService game = gameIn("UTC");

    private Room room;

    private GameService gameIn(String zone) {
        var properties = new GameProperties(List.of(), "en", new GameProperties.Daily(ZoneId.of(zone)));
        return new GameService(new RoomRegistry(clock), catalog, properties, clock, ObservationRegistry.NOOP);
    }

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
        assertThat(game.start(room, "ann", new LevelChoice.Random(new Difficulty(3)), GameMode.COZY)).isInstanceOf(StartResult.NoLevel.class);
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

    @Test
    void hostStartsTheDailyOfAnyDayOfTheWeek() {
        catalog.dailies.add(TODAY.minusDays(6));

        StartResult result = game.start(room, "ann", new LevelChoice.Daily(TODAY.minusDays(6)), GameMode.COZY);

        assertThat(result).isEqualTo(new StartResult.Started(LEVEL, GameMode.COZY));
    }

    @Test
    void aDailyOutsideTheWeekIsRefusedEvenIfItExists() {
        catalog.dailies.addAll(List.of(TODAY.minusDays(7), TODAY.plusDays(1)));

        for (LocalDate date : catalog.dailies) {
            assertThat(game.start(room, "ann", new LevelChoice.Daily(date), GameMode.COZY))
                    .isEqualTo(new StartResult.NoDaily());
        }
        assertThat(room.view().state()).isEqualTo(RoomState.LOBBY);
    }

    @Test
    void aDayWithoutADailyStartsNothing() {
        assertThat(game.start(room, "ann", new LevelChoice.Daily(TODAY), GameMode.COZY))
                .isEqualTo(new StartResult.NoDaily());
    }

    @Test
    void theConfiguredZoneDecidesWhenANewDayStarts() {
        clock.advance(Duration.ofHours(15)); // 15:00 UTC is midnight in Tokyo

        assertThat(gameIn("UTC").dailiesOfThisWeek().today()).isEqualTo(TODAY);
        assertThat(gameIn("Asia/Tokyo").dailiesOfThisWeek().today()).isEqualTo(TODAY.plusDays(1));
    }

    private static final class FakeLevelCatalog implements LevelCatalog {
        final List<LocalDate> dailies = new ArrayList<>();
        int calls;
        String lastLocale;

        @Override
        public Optional<Level> randomLevel(Difficulty difficulty, LocalDate today, String locale) {
            calls++;
            lastLocale = locale;
            return Optional.of(LEVEL).filter(level -> level.difficulty().equals(difficulty));
        }

        @Override
        public Optional<Level> dailyLevel(LocalDate date, String locale) {
            return Optional.of(LEVEL).filter(_ -> dailies.contains(date));
        }

        @Override
        public List<DailySummary> dailiesOfWeek(LocalDate today) {
            return dailies.stream().map(date -> new DailySummary(date, LEVEL.difficulty(), "market")).toList();
        }
    }
}
