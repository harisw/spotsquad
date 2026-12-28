package com.hiddenobject.game.domain;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RoomTest {
    private final MutableClock clock = new MutableClock();
    private final Level level = new Level(1, "/levels/test.png", 800, 600, new Difficulty(2), List.of(
            new HiddenObject("car", "car", null, Region.of(Region.Shape.ELLIPSE, 0.4, 0.4, 0.2, 0.2)),
            new HiddenObject("cup", "cup", null, new Rect(0.0, 0.0, 0.1, 0.1))));
    private Room room;

    @BeforeEach
    void setUp() {
        room = new Room("TEST", false, clock);
        room.join(new Player("ann", "Ann"));
        room.join(new Player("bob", "Bob"));
    }

    @Test
    void onlyTheHostCanStart() {
        assertThat(room.start("bob", level, GameMode.COZY)).isInstanceOf(StartResult.NotHost.class);
        assertThat(room.start("ann", level, GameMode.COZY)).isInstanceOf(StartResult.Started.class);
    }

    @Test
    void wrongClickStartsACooldown() {
        room.start("ann", level, GameMode.COZY);
        assertThat(room.click("bob", new Point(0.9, 0.9))).isInstanceOf(ClickOutcome.Miss.class);
        assertThat(room.click("bob", new Point(0.5, 0.5))).isInstanceOf(ClickOutcome.CoolingDown.class);

        clock.advance(Duration.ofSeconds(2));
        assertThat(room.click("bob", new Point(0.5, 0.5))).isInstanceOf(ClickOutcome.Found.class);
    }

    @Test
    void ellipseCornersAreOutside() {
        room.start("ann", level, GameMode.COZY);
        assertThat(room.click("ann", new Point(0.41, 0.41))).isInstanceOf(ClickOutcome.Miss.class);
    }

    @Test
    void lastFindEndsTheRound() {
        room.start("ann", level, GameMode.COZY);
        room.click("ann", new Point(0.5, 0.5));
        clock.advance(Duration.ofSeconds(12));

        assertThat(room.click("bob", new Point(0.05, 0.05)))
                .isInstanceOfSatisfying(ClickOutcome.RoundOver.class, over -> {
                    assertThat(over.result().elapsed()).isEqualTo(Duration.ofSeconds(12));
                    assertThat(over.result().foundCountByPlayer()).containsEntry("ann", 1).containsEntry("bob", 1);
                    assertThat(over.result().end()).isEqualTo(RoundEnd.CLEARED);
                    assertThat(over.result().unfound()).isEmpty();
                });
        assertThat(room.view().state()).isEqualTo(RoomState.FINISHED);
    }

    @Test
    void aCozyRoundNeverRunsOutOfTime() {
        room.start("ann", level, GameMode.COZY);
        clock.advance(Duration.ofHours(1));

        assertThat(room.endIfTimeUp()).isEmpty();
        assertThat(room.view().timeLeft()).isNull();
        assertThat(room.click("ann", new Point(0.5, 0.5))).isInstanceOf(ClickOutcome.Found.class);
    }

    @Test
    void aTimeAttackEndsAfterTwoMinutesAndRevealsTheRest() {
        room.start("ann", level, GameMode.TIME_ATTACK);
        room.click("bob", new Point(0.5, 0.5));
        clock.advance(Duration.ofSeconds(119));
        assertThat(room.endIfTimeUp()).isEmpty();
        assertThat(room.view().timeLeft()).isEqualTo(Duration.ofSeconds(1));

        clock.advance(Duration.ofSeconds(2)); // noticed a second late
        assertThat(room.endIfTimeUp()).hasValueSatisfying(result -> {
            assertThat(result.end()).isEqualTo(RoundEnd.TIME_UP);
            assertThat(result.elapsed()).isEqualTo(Duration.ofMinutes(2));
            assertThat(result.unfound()).extracting(HiddenObject::slug).containsExactly("cup");
        });
        assertThat(room.view().state()).isEqualTo(RoomState.FINISHED);
        assertThat(room.endIfTimeUp()).isEmpty();
    }

    @Test
    void aClickAtTheDeadlineIsTooLateEvenBeforeTheRoundIsEnded() {
        room.start("ann", level, GameMode.TIME_ATTACK);
        clock.advance(Duration.ofMinutes(2));
        assertThat(room.click("ann", new Point(0.5, 0.5))).isInstanceOf(ClickOutcome.NotPlaying.class);
    }

    @Test
    void onlyTheHostCanGiveUpAndOnlyDuringARound() {
        assertThat(room.giveUp("ann")).isInstanceOf(GiveUpResult.NotPlaying.class);
        room.start("ann", level, GameMode.COZY);
        assertThat(room.giveUp("bob")).isInstanceOf(GiveUpResult.NotHost.class);

        assertThat(room.giveUp("ann")).isInstanceOfSatisfying(GiveUpResult.Ended.class, ended -> {
            assertThat(ended.result().end()).isEqualTo(RoundEnd.GIVEN_UP);
            assertThat(ended.result().unfound()).extracting(HiddenObject::slug).containsExactly("car", "cup");
        });
        assertThat(room.click("ann", new Point(0.5, 0.5))).isInstanceOf(ClickOutcome.NotPlaying.class);
    }

    @Test
    void theNextRoundForgetsTheLastResult() {
        room.start("ann", level, GameMode.TIME_ATTACK);
        room.giveUp("ann");
        assertThat(room.view().result()).isNotNull();

        room.start("ann", level, GameMode.COZY);
        assertThat(room.view().result()).isNull(); // it holds answers
        assertThat(room.view().timeLeft()).isNull();
    }

    @Test
    void theRoomSharesThreeHintsPerLevel() {
        room.start("ann", level, GameMode.COZY);

        assertThat(room.hint()).isInstanceOfSatisfying(HintResult.Hinted.class, hint -> {
            assertThat(hint.object().slug()).isEqualTo("car");
            assertThat(hint.area()).isEqualTo(new Rect(0.5, 0.5, 0.25, 0.25)); // the cell with the car's centre
            assertThat(hint.hintsLeft()).isEqualTo(2);
        });
        assertThat(room.hint()).isInstanceOfSatisfying(HintResult.Hinted.class,
                hint -> assertThat(hint.object().slug()).isEqualTo("cup")); // not the same one again
        assertThat(room.hint()).isInstanceOf(HintResult.Hinted.class);
        assertThat(room.hint()).isInstanceOf(HintResult.NoneLeft.class);
        assertThat(room.view().foundBy()).isEmpty();

        room.giveUp("ann");
        assertThat(room.hint()).isInstanceOf(HintResult.NotPlaying.class);
        room.start("ann", level, GameMode.COZY);
        assertThat(room.view().hintsLeft()).isEqualTo(3);
    }

    @Test
    void aHintSkipsWhatIsFound() {
        room.start("ann", level, GameMode.COZY);
        room.click("ann", new Point(0.5, 0.5));

        assertThat(room.hint()).isInstanceOfSatisfying(HintResult.Hinted.class,
                hint -> assertThat(hint.object().slug()).isEqualTo("cup"));
    }

    @Test
    void aSoloRoomIsOnlyForItsFirstPlayer() {
        Room solo = new Room("SOLO", true, clock);
        Player ann = new Player("ann", "Ann");
        solo.join(ann);
        solo.disconnect("ann");

        assertThat(solo.join(new Player("bob", "Bob"))).isInstanceOf(JoinResult.Full.class);
        assertThat(solo.join(ann)).isInstanceOf(JoinResult.Joined.class);
    }

    @Test
    void hostMovesToTheNextOnlinePlayer() {
        room.disconnect("ann");
        assertThat(room.view().hostId()).isEqualTo("bob");
    }

    @Test
    void fifthPlayerIsRefused() {
        room.join(new Player("c", "C"));
        room.join(new Player("d", "D"));
        assertThat(room.join(new Player("e", "E"))).isInstanceOf(JoinResult.Full.class);
    }

    @Test
    void pointsOutsideTheImageAreRejected() {
        assertThatThrownBy(() -> new Point(1.2, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}