package com.hiddenobject.game.redis;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.hiddenobject.game.application.RoomStore;
import com.hiddenobject.game.domain.Ellipse;
import com.hiddenobject.game.domain.Rect;
import com.hiddenobject.game.domain.Region;
import com.hiddenobject.game.domain.Room;
import com.hiddenobject.game.domain.RoomSnapshot;
import com.hiddenobject.game.domain.RoomState;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Rooms in Redis (ADR-16): one hash per room, {@code v} (its version) and {@code s} (its snapshot as JSON).
 * A save goes through only if the version is still the one that was read, which makes {@link #update} the room's
 * consistency boundary across every replica, the way {@code synchronized} was inside one JVM.
 */
@Component
class RedisRoomStore implements RoomStore {
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // no 0/O or 1/I for readability
    private static final int CODE_LENGTH = 6;
    private static final String DEADLINES = "spotsquad:deadlines"; // room code, scored by its round's deadline
    private static final Duration CONNECTED_ROOM_TTL = Duration.ofHours(24); // a safety net: every save renews it
    private static final int MAX_ATTEMPTS = 10; // four players clicking every 2 s rarely collide even twice

    // Writes only if the room's version is still ARGV[1], so two replicas can never both save the same version.
    private static final RedisScript<Long> SAVE = RedisScript.of("""
            local v = redis.call('HGET', KEYS[1], 'v') or '0'
            if v ~= ARGV[1] then return 0 end
            redis.call('HSET', KEYS[1], 'v', ARGV[2], 's', ARGV[3])
            redis.call('PEXPIRE', KEYS[1], ARGV[4])
            if ARGV[5] == '' then redis.call('ZREM', KEYS[2], ARGV[6])
            else redis.call('ZADD', KEYS[2], ARGV[5], ARGV[6]) end
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    RedisRoomStore(StringRedisTemplate redis, JsonMapper json, Clock clock) {
        this.redis = redis;
        // The domain carries no annotations, so the one thing JSON needs to know, which shape a Region is, is added here.
        this.json = json.rebuild().addMixIn(Region.class, RegionJson.class).build();
        this.clock = clock;
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "shape")
    @JsonSubTypes({@JsonSubTypes.Type(value = Rect.class, name = "rect"),
            @JsonSubTypes.Type(value = Ellipse.class, name = "ellipse")})
    private interface RegionJson {}

    @Override
    public String create() {
        while (true) {
            Room room = new Room(newCode(), clock);
            if (save(room.code(), "0", room.snapshot())) return room.code(); // "0": only if the code is unused
        }
    }

    @Override
    public <T> Optional<T> read(String code, Function<Room, T> query) {
        Object saved = redis.opsForHash().get(key(code), "s");
        if (saved == null) return Optional.empty();
        return Optional.of(query.apply(Room.restore(parse((String) saved), clock)));
    }

    @Override
    public <T> Optional<T> update(String code, Function<Room, T> command) {
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            List<Object> fields = redis.opsForHash().multiGet(key(code), List.of("v", "s"));
            if (fields.get(0) == null || fields.get(1) == null) {
                redis.opsForZSet().remove(DEADLINES, code); // it expired: forget its deadline too
                return Optional.empty();
            }
            RoomSnapshot before = parse((String) fields.get(1));
            Room room = Room.restore(before, clock);
            T result = command.apply(room);
            RoomSnapshot after = room.snapshot();
            // A refused click or a round that isn't over yet changes nothing: no write, and no conflict for others.
            if (after.equals(before) || save(code, (String) fields.get(0), after)) return Optional.of(result);
        }
        throw new IllegalStateException("Room " + code + " kept changing: " + MAX_ATTEMPTS + " saves lost in a row");
    }

    @Override
    public List<String> findCodesPastDeadline(Instant now) {
        var codes = redis.opsForZSet().rangeByScore(DEADLINES, Double.NEGATIVE_INFINITY, now.toEpochMilli());
        return codes == null ? List.of() : List.copyOf(codes);
    }

    private boolean save(String code, String expectedVersion, RoomSnapshot room) {
        String nextVersion = String.valueOf(Long.parseLong(expectedVersion) + 1);
        Duration ttl = room.hasConnectedPlayers() ? CONNECTED_ROOM_TTL : Room.EMPTY_ROOM_TTL;
        String deadline = room.state() == RoomState.PLAYING && room.deadline() != null
                ? String.valueOf(room.deadline().toEpochMilli()) : "";
        Long saved = redis.execute(SAVE, List.of(key(code), DEADLINES),
                expectedVersion, nextVersion, json.writeValueAsString(room), String.valueOf(ttl.toMillis()), deadline, code);
        return saved != null && saved == 1;
    }

    private RoomSnapshot parse(String saved) {
        return json.readValue(saved, RoomSnapshot.class);
    }

    private static String key(String code) {
        return "spotsquad:room:" + code;
    }

    private String newCode() {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }
}
