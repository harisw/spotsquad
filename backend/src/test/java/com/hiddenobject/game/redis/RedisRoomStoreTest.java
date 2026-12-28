package com.hiddenobject.game.redis;

import com.hiddenobject.game.domain.*;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Against a real Redis: the version check is a Lua script, and only Redis runs it. */
class RedisRoomStoreTest {
    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:8-alpine")).withExposedPorts(6379);
    private static LettuceConnectionFactory connections;
    private static StringRedisTemplate redis;

    private static final Level LEVEL = new Level(1, "/levels/test.png", 800, 600, new Difficulty(2), List.of(
            new HiddenObject("key", "Key", null, new Rect(0.4, 0.4, 0.2, 0.2)),
            new HiddenObject("cup", "Cup", null, new Ellipse(0.05, 0.05, 0.05, 0.05))));

    private final MutableClock clock = new MutableClock();

    @BeforeAll
    static void startRedis() {
        REDIS.start();
        connections = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        connections.afterPropertiesSet();
        redis = new StringRedisTemplate(connections);
    }

    @AfterAll
    static void stopRedis() {
        connections.destroy();
        REDIS.stop();
    }

    @BeforeEach
    void emptyRedis() {
        redis.execute((org.springframework.data.redis.core.RedisCallback<Void>) c -> {
            c.serverCommands().flushAll();
            return null;
        });
    }

    /** A second replica: its own store, the same Redis. */
    private RedisRoomStore replica() {
        return new RedisRoomStore(redis, JsonMapper.builder().build(), clock);
    }

    @Test
    void aRoomComesBackAsItWasSaved() {
        RedisRoomStore store = replica();
        String code = store.create(true);
        store.update(code, room -> room.join(new Player("ann", "Ann")));
        store.update(code, room -> room.start("ann", LEVEL, GameMode.TIME_ATTACK));
        store.update(code, Room::hint);
        store.update(code, room -> room.click("ann", new Point(0.9, 0.9))); // a miss: a cooldown to keep

        RoomSnapshot saved = store.read(code, Room::snapshot).orElseThrow();

        assertThat(saved.level()).isEqualTo(LEVEL); // both shapes of Region survive JSON
        assertThat(saved.state()).isEqualTo(RoomState.PLAYING);
        assertThat(saved.cooldownUntil()).containsKey("ann");
        assertThat(saved.solo()).isTrue();
        assertThat(saved.hinted()).containsExactly("key");
        assertThat(replica().read(code, Room::snapshot)).contains(saved);
    }

    @Test
    void aRoomSavedBeforeADeployGoesOnAfterIt() {
        RedisRoomStore store = replica();
        String code = store.create(false);
        store.update(code, room -> room.join(new Player("ann", "Ann")));
        store.update(code, room -> room.start("ann", LEVEL, GameMode.COZY));
        String key = "spotsquad:room:" + code;
        String saved = redis.<String, String>opsForHash().get(key, "s");
        String fromTheOldVersion = saved.replace("\"solo\":false,", "").replace("\"hinted\":[],", "")
                .replace("\"meaning\":null,", "");
        assertThat(fromTheOldVersion).doesNotContain("solo", "hinted", "meaning");
        redis.opsForHash().put(key, "s", fromTheOldVersion);

        assertThat(store.update(code, Room::hint)).containsInstanceOf(HintResult.Hinted.class);
    }

    @RepeatedTest(20)
    void simultaneousClicksOnTwoReplicasGiveExactlyOneFind() throws Exception {
        String code = replica().create(false);
        for (int i = 0; i < Room.MAX_PLAYERS; i++) {
            Player player = new Player("p" + i, "P" + i);
            replica().update(code, room -> room.join(player));
        }
        replica().update(code, room -> room.start("p0", LEVEL, GameMode.COZY));

        List<RedisRoomStore> replicas = List.of(replica(), replica());
        CyclicBarrier startLine = new CyclicBarrier(Room.MAX_PLAYERS);
        List<Callable<ClickOutcome>> clicks = new ArrayList<>();
        for (int i = 0; i < Room.MAX_PLAYERS; i++) {
            String id = "p" + i;
            RedisRoomStore store = replicas.get(i % 2);
            clicks.add(() -> {
                startLine.await();
                return store.update(code, room -> room.click(id, new Point(0.5, 0.5))).orElseThrow();
            });
        }

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<ClickOutcome> outcomes = new ArrayList<>();
            for (Future<ClickOutcome> f : pool.invokeAll(clicks)) outcomes.add(f.get());

            assertThat(outcomes).filteredOn(o -> o instanceof ClickOutcome.Found).hasSize(1);
            assertThat(outcomes).filteredOn(o -> o instanceof ClickOutcome.AlreadyFound).hasSize(3);
        }
    }

    @Test
    void aRoomNobodyIsInExpiresAfterTwoMinutes() {
        RedisRoomStore store = replica();
        String code = store.create(false);
        assertThat(ttlOf(code)).isBetween(Duration.ofMinutes(1), Room.EMPTY_ROOM_TTL);

        store.update(code, room -> room.join(new Player("ann", "Ann")));
        assertThat(ttlOf(code)).isGreaterThan(Duration.ofHours(1));

        store.update(code, room -> room.disconnect("ann"));
        assertThat(ttlOf(code)).isLessThanOrEqualTo(Room.EMPTY_ROOM_TTL);
    }

    @Test
    void aTimedRoundIsListedOnceItsDeadlinePasses() {
        RedisRoomStore store = replica();
        String code = store.create(false);
        store.update(code, room -> room.join(new Player("ann", "Ann")));
        store.update(code, room -> room.start("ann", LEVEL, GameMode.TIME_ATTACK));
        assertThat(store.findCodesPastDeadline(clock.instant())).isEmpty();

        clock.advance(Duration.ofMinutes(2));
        assertThat(store.findCodesPastDeadline(clock.instant())).containsExactly(code);

        assertThat(store.update(code, Room::endIfTimeUp).orElseThrow()).isPresent();
        assertThat(store.update(code, Room::endIfTimeUp).orElseThrow()).isEmpty(); // the other replicas find nothing
        assertThat(store.findCodesPastDeadline(clock.instant())).isEmpty();
    }

    @Test
    void anExpiredRoomAnswersNothing() {
        RedisRoomStore store = replica();
        String code = store.create(false);
        redis.delete("spotsquad:room:" + code);

        assertThat(store.update(code, room -> room.join(new Player("ann", "Ann")))).isEmpty();
        assertThat(store.read(code, Room::view)).isEmpty();
    }

    @Test
    void anExpiredRoomsDeadlineIsForgotten() {
        RedisRoomStore store = replica();
        String code = store.create(false);
        store.update(code, room -> room.join(new Player("ann", "Ann")));
        store.update(code, room -> room.start("ann", LEVEL, GameMode.TIME_ATTACK));
        redis.delete("spotsquad:room:" + code);
        clock.advance(Duration.ofMinutes(2));
        assertThat(store.findCodesPastDeadline(clock.instant())).containsExactly(code);

        assertThat(store.update(code, Room::endIfTimeUp)).isEmpty();

        assertThat(store.findCodesPastDeadline(clock.instant())).isEmpty();
    }

    @Test
    void aCommandRunsAgainWhenAnotherReplicaSavedFirst() {
        RedisRoomStore store = replica();
        String code = store.create(false);
        List<Integer> playersSeen = new ArrayList<>();

        store.update(code, room -> {
            playersSeen.add(room.view().players().size());
            boolean firstRun = playersSeen.size() == 1;
            if (firstRun) {
                replica().update(code, other -> other.join(new Player("bob", "Bob")));
            }
            return room.join(new Player("ann", "Ann"));
        });

        assertThat(playersSeen).containsExactly(0, 1);
        assertThat(store.read(code, Room::view).orElseThrow().players()).hasSize(2);
    }

    private Duration ttlOf(String code) {
        Long millis = redis.getExpire("spotsquad:room:" + code, TimeUnit.MILLISECONDS);
        return Duration.ofMillis(millis == null ? -1 : millis);
    }
}
