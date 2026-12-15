package com.hiddenobject.game.domain;

import org.junit.jupiter.api.RepeatedTest;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

class RoomConcurrencyTest {
    private final Level level = new Level(1, "/levels/test.png", 800, 600, new Difficulty(2), List.of(
            new HiddenObject("key", "key", new Rect(0.4, 0.4, 0.2, 0.2)),
            new HiddenObject("cup", "cup", new Rect(0.0, 0.0, 0.1, 0.1))));

    @RepeatedTest(200)
    void simultaneousClicksOnOneObjectGiveExactlyOneCredit() throws Exception {
        Room room = new Room("RACE", Clock.systemUTC());
        for (int i = 0; i < Room.MAX_PLAYERS; i++) room.join(new Player("p" + i, "P" + i));
        room.start("p0", level, GameMode.COZY);

        CyclicBarrier startLine = new CyclicBarrier(Room.MAX_PLAYERS); // release all threads together
        List<Callable<ClickOutcome>> clicks = new ArrayList<>();
        for (int i = 0; i < Room.MAX_PLAYERS; i++) {
            String id = "p" + i;
            clicks.add(() -> {
                startLine.await();
                return room.click(id, new Point(0.5, 0.5));
            });
        }

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<ClickOutcome> outcomes = new ArrayList<>();
            for (Future<ClickOutcome> f : pool.invokeAll(clicks)) outcomes.add(f.get());

            assertThat(outcomes).filteredOn(o -> o instanceof ClickOutcome.Found).hasSize(1);
            assertThat(outcomes).filteredOn(o -> o instanceof ClickOutcome.AlreadyFound).hasSize(3);
        }
    }
}