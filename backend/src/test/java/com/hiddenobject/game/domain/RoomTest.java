package com.hiddenobject.game.domain;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RoomTest {
    private final MutableClock clock = new MutableClock();
    private final Level level = new Level(1, "/levels/test.png", 800, 600, List.of(
            new HiddenObject("car", "car", Region.of(Region.Shape.ELLIPSE, 0.4, 0.4, 0.2, 0.2)),
            new HiddenObject("cup", "cup", new Rect(0.0, 0.0, 0.1, 0.1))));
    private Room room;

    @BeforeEach
    void setUp() {
        room = new Room("TEST", clock);
        room.join(new Player("ann", "Ann"));
        room.join(new Player("bob", "Bob"));
    }

    @Test
    void onlyTheHostCanStart() {
        assertThat(room.start("bob", level)).isInstanceOf(StartResult.NotHost.class);
        assertThat(room.start("ann", level)).isInstanceOf(StartResult.Started.class);
    }

    @Test
    void wrongClickStartsACooldown() {
        room.start("ann", level);
        assertThat(room.click("bob", new Point(0.9, 0.9))).isInstanceOf(ClickOutcome.Miss.class);
        assertThat(room.click("bob", new Point(0.5, 0.5))).isInstanceOf(ClickOutcome.CoolingDown.class);

        clock.advance(Duration.ofSeconds(2));
        assertThat(room.click("bob", new Point(0.5, 0.5))).isInstanceOf(ClickOutcome.Found.class);
    }

    @Test
    void ellipseCornersAreOutside() {
        room.start("ann", level);
        assertThat(room.click("ann", new Point(0.41, 0.41))).isInstanceOf(ClickOutcome.Miss.class);
    }

    @Test
    void lastFindEndsTheRound() {
        room.start("ann", level);
        room.click("ann", new Point(0.5, 0.5));
        clock.advance(Duration.ofSeconds(12));

        assertThat(room.click("bob", new Point(0.05, 0.05)))
                .isInstanceOfSatisfying(ClickOutcome.RoundOver.class, over -> {
                    assertThat(over.elapsed()).isEqualTo(Duration.ofSeconds(12));
                    assertThat(over.foundCountByPlayer()).containsEntry("ann", 1).containsEntry("bob", 1);
                });
        assertThat(room.view().state()).isEqualTo(RoomState.FINISHED);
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