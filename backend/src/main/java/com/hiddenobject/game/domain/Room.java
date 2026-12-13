package com.hiddenobject.game.domain;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

public final class Room {
    public static final int MAX_PLAYERS = 4;
    static final Duration WRONG_CLICK_COOLDOWN = Duration.ofSeconds(2);
    static final Duration EMPTY_ROOM_TTL = Duration.ofMinutes(2);

    private final String code;
    private final Clock clock;

    // Insertion order = join order, which decides who becomes host.
    private final Map<String, Player> players = new LinkedHashMap<>();

    //Storing opened connection per player
    private final Map<String, Integer> connections = new HashMap<>();

    private final Map<String, String> foundBy = new LinkedHashMap<>(); // object slug -> player id
    private final Map<String, Instant> cooldownUntil = new HashMap<>();

    private RoomState state = RoomState.LOBBY;
    private Level level;
    private Instant startedAt;
    private Instant lastSeenOnline;
    private boolean closed;

    public Room(String code, Clock clock) {
        this.code = code;
        this.clock = clock;
        this.lastSeenOnline = clock.instant();
    }

    public String code() {
        return code;
    }

    public synchronized JoinResult join(Player player) {
        if (closed) return new JoinResult.Closed();
        boolean known = players.containsKey(player.id());
        if (!known && players.size() >= MAX_PLAYERS) return new JoinResult.Full();
        players.putIfAbsent(player.id(), player);
        int before = connections.getOrDefault(player.id(), 0);
        connections.put(player.id(), before +1);
        return new JoinResult.Joined(before == 0, view());
    }

    public synchronized DisconnectResult disconnect(String playerId) {
        int left = connections.getOrDefault(playerId, 0) - 1;
        if (left > 0) {
            connections.put(playerId, left);
            return new DisconnectResult(false, hostId());
        }
        connections.remove(playerId);
        if (connections.isEmpty()) lastSeenOnline = clock.instant();
        return new DisconnectResult(true, hostId());
    }

    public synchronized StartResult start(String playerId, Level nextLevel) {
        if (!playerId.equals(hostId())) return new StartResult.NotHost();
        if (state == RoomState.PLAYING) return new StartResult.AlreadyPlaying();

        level = nextLevel;
        foundBy.clear();
        cooldownUntil.clear();
        startedAt = clock.instant();
        state = RoomState.PLAYING;
        return new StartResult.Started(level);
    }

    public synchronized ClickOutcome click(String playerId, Point point) {
        if (state != RoomState.PLAYING) return new ClickOutcome.NotPlaying();
        Instant now = clock.instant();

        Instant until = cooldownUntil.get(playerId);
        if (until != null && now.isBefore(until)) {
            return new ClickOutcome.CoolingDown(Duration.between(now, until));
        }

        for (HiddenObject object : level.objects()) {
            if (!object.region().contains(point)) continue;
            if (foundBy.containsKey(object.slug())) return new ClickOutcome.AlreadyFound();

            foundBy.put(object.slug(), playerId);
            if (foundBy.size() < level.objects().size()) {
                return new ClickOutcome.Found(object, playerId);
            }
            state = RoomState.FINISHED;
            return new ClickOutcome.RoundOver(object, playerId, Duration.between(startedAt, now), countByPlayer());
        }
        cooldownUntil.put(playerId, now.plus(WRONG_CLICK_COOLDOWN));
        return new ClickOutcome.Miss(point, WRONG_CLICK_COOLDOWN);
    }

    public synchronized RoomView view() {
        List<RoomView.PlayerView> list = new ArrayList<>();
        for (Player p : players.values()) {
            list.add(new RoomView.PlayerView(p, connections.containsKey(p.id())));
        }
        return new RoomView(code, state, hostId(), List.copyOf(list), level, Map.copyOf(foundBy));
    }

    public synchronized boolean closeIfAbandoned() {
        if (closed) return true;
        boolean abandoned = connections.isEmpty()
                && Duration.between(lastSeenOnline, clock.instant()).compareTo(EMPTY_ROOM_TTL) >= 0;
        if (abandoned) closed = true;
        return closed;
    }

    private String hostId() {
        for (String id : players.keySet()) {
            if (connections.containsKey(id)) return id;
        }
        return null;
    }

    public synchronized boolean isHost(String playerId) {
        return playerId.equals(hostId());
    }

    private Map<String, Integer> countByPlayer() {
        Map<String, Integer> counts = new HashMap<>();
        foundBy.values().forEach(id -> counts.merge(id, 1, Integer::sum));
        return Map.copyOf(counts);
    }
}
