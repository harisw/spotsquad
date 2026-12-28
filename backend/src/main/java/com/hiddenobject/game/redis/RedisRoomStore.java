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
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/** Rooms in Redis, saved with optimistic locking (ADR-16). */
@Component
class RedisRoomStore implements RoomStore {
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // no 0/O or 1/I for readability
    private static final int CODE_LENGTH = 6;
    private static final String DEADLINES = "spotsquad:deadlines";
    private static final String VERSION = "v";
    private static final String SNAPSHOT = "s";
    private static final String NEVER_SAVED = "0";
    private static final Duration CONNECTED_ROOM_TTL = Duration.ofHours(24);
    private static final int MAX_UPDATE_ATTEMPTS = 10;

    private static final RedisScript<Boolean> SAVE = RedisScript.of("""
            local room, deadlines = unpack(KEYS)
            local expectedVersion, snapshot, ttlMillis, deadline, code = unpack(ARGV)

            local version = redis.call('HGET', room, 'v') or '0'
            if version ~= expectedVersion then return 0 end

            redis.call('HSET', room, 'v', version + 1, 's', snapshot)
            redis.call('PEXPIRE', room, ttlMillis)
            if deadline == '' then redis.call('ZREM', deadlines, code)
            else redis.call('ZADD', deadlines, deadline, code) end
            return 1
            """, Boolean.class);

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    RedisRoomStore(StringRedisTemplate redis, JsonMapper json, Clock clock) {
        this.redis = redis;
        this.json = json.rebuild()
                .addMixIn(Region.class, RegionJson.class)
                // A deploy meets rooms the previous version saved, without the newest fields.
                .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .build();
        this.clock = clock;
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "shape")
    @JsonSubTypes({@JsonSubTypes.Type(value = Rect.class, name = "rect"),
            @JsonSubTypes.Type(value = Ellipse.class, name = "ellipse")})
    private interface RegionJson {}

    @Override
    public String create(boolean solo) {
        while (true) {
            Room room = new Room(newCode(), solo, clock);
            if (save(room.code(), NEVER_SAVED, room.snapshot())) return room.code();
        }
    }

    @Override
    public <T> Optional<T> read(String code, Function<Room, T> query) {
        String snapshot = redis.<String, String>opsForHash().get(key(code), SNAPSHOT);
        if (snapshot == null) return Optional.empty();

        Room room = Room.restore(parse(snapshot), clock);
        return Optional.of(query.apply(room));
    }

    @Override
    public <T> Optional<T> update(String code, Function<Room, T> command) {
        for (int attempt = 0; attempt < MAX_UPDATE_ATTEMPTS; attempt++) {
            List<String> saved = redis.<String, String>opsForHash().multiGet(key(code), List.of(VERSION, SNAPSHOT));
            String version = saved.getFirst();
            boolean roomExpired = version == null;
            if (roomExpired) {
                redis.opsForZSet().remove(DEADLINES, code);
                return Optional.empty();
            }

            RoomSnapshot before = parse(saved.getLast());
            Room room = Room.restore(before, clock);
            T result = command.apply(room);
            RoomSnapshot after = room.snapshot();

            boolean unchanged = after.equals(before);
            if (unchanged || save(code, version, after)) return Optional.of(result);
        }
        throw new IllegalStateException("Room " + code + " kept changing: " + MAX_UPDATE_ATTEMPTS + " saves lost in a row");
    }

    @Override
    public List<String> findCodesPastDeadline(Instant now) {
        return List.copyOf(redis.opsForZSet().rangeByScore(DEADLINES, Double.NEGATIVE_INFINITY, now.toEpochMilli()));
    }

    private boolean save(String code, String expectedVersion, RoomSnapshot snapshot) {
        Duration ttl = snapshot.hasConnectedPlayers() ? CONNECTED_ROOM_TTL : Room.EMPTY_ROOM_TTL;
        boolean clockIsRunning = snapshot.state() == RoomState.PLAYING && snapshot.deadline() != null;
        String deadline = clockIsRunning ? String.valueOf(snapshot.deadline().toEpochMilli()) : "";
        return redis.execute(SAVE, List.of(key(code), DEADLINES),
                expectedVersion, json.writeValueAsString(snapshot), String.valueOf(ttl.toMillis()), deadline, code);
    }

    private RoomSnapshot parse(String snapshot) {
        return json.readValue(snapshot, RoomSnapshot.class);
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
