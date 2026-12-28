package com.hiddenobject.game.domain;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** Not thread-safe: every command works on its own copy (see RoomStore.update). */
public final class Room {
    public static final int MAX_PLAYERS = 4;
    public static final int HINTS_PER_LEVEL = 3;
    private static final int HINT_GRID = 4; // a hint shows one cell of the picture cut into 4 by 4
    static final Duration WRONG_CLICK_COOLDOWN = Duration.ofSeconds(2);
    /** How long a room nobody is connected to lives on. The store enforces it, by expiring what it saved. */
    public static final Duration EMPTY_ROOM_TTL = Duration.ofMinutes(2);

    private final String code;
    private final boolean solo;
    private final Clock clock;

    // Insertion order = join order, which decides who becomes host.
    private final Map<String, Player> players = new LinkedHashMap<>();

    //Storing opened connection per player
    private final Map<String, Integer> connections = new HashMap<>();

    private final Map<String, String> foundBy = new LinkedHashMap<>(); // object slug -> player id
    private final List<String> hinted = new ArrayList<>(); // object slugs, one per hint used
    private final Map<String, Instant> cooldownUntil = new HashMap<>();

    private RoomState state = RoomState.LOBBY;
    private Level level;
    private GameMode mode;
    private Instant startedAt;
    private Instant deadline; // null: this round has no time limit
    private RoundResult result; // null until the round is over

    public Room(String code, boolean solo, Clock clock) {
        this.code = code;
        this.solo = solo;
        this.clock = clock;
    }

    /** The room as a store saved it. Every rule works on it as if it had never left memory. */
    public static Room restore(RoomSnapshot saved, Clock clock) {
        Room room = new Room(saved.code(), saved.solo(), clock);
        saved.players().forEach(p -> room.players.put(p.id(), p));
        room.connections.putAll(saved.connections());
        room.foundBy.putAll(saved.foundBy());
        room.hinted.addAll(saved.hinted());
        room.cooldownUntil.putAll(saved.cooldownUntil());
        room.state = saved.state();
        room.level = saved.level();
        room.mode = saved.mode();
        room.startedAt = saved.startedAt();
        room.deadline = saved.deadline();
        room.result = saved.result();
        return room;
    }

    public RoomSnapshot snapshot() {
        return new RoomSnapshot(code, solo, List.copyOf(players.values()), connections, foundBy, hinted, cooldownUntil,
                state, level, mode, startedAt, deadline, result);
    }

    public String code() {
        return code;
    }

    public JoinResult join(Player player) {
        boolean known = players.containsKey(player.id());
        int seats = solo ? 1 : MAX_PLAYERS;
        if (!known && players.size() >= seats) return new JoinResult.Full();
        players.putIfAbsent(player.id(), player);
        int openSockets = connections.getOrDefault(player.id(), 0);
        connections.put(player.id(), openSockets + 1);
        return new JoinResult.Joined(openSockets == 0, view());
    }

    public DisconnectResult disconnect(String playerId) {
        int remainingSockets = connections.getOrDefault(playerId, 0) - 1;
        if (remainingSockets > 0) {
            connections.put(playerId, remainingSockets);
            return new DisconnectResult(false, hostId());
        }
        connections.remove(playerId);
        return new DisconnectResult(true, hostId());
    }

    public StartResult start(String playerId, Level nextLevel, GameMode nextMode) {
        if (!playerId.equals(hostId())) return new StartResult.NotHost();
        if (state == RoomState.PLAYING) return new StartResult.AlreadyPlaying();

        level = nextLevel;
        mode = nextMode;
        result = null;
        foundBy.clear();
        hinted.clear();
        cooldownUntil.clear();
        startedAt = clock.instant();
        deadline = mode.timeLimit().map(startedAt::plus).orElse(null);
        state = RoomState.PLAYING;
        return new StartResult.Started(level, mode);
    }

    public ClickOutcome click(String playerId, Point point) {
        Instant now = clock.instant();
        if (!isRunning(now)) return new ClickOutcome.NotPlaying();

        Instant until = cooldownUntil.get(playerId);
        if (until != null && now.isBefore(until)) {
            return new ClickOutcome.CoolingDown();
        }

        for (HiddenObject object : level.objects()) {
            if (!object.region().contains(point)) continue;
            if (foundBy.containsKey(object.slug())) return new ClickOutcome.AlreadyFound();

            foundBy.put(object.slug(), playerId);
            if (foundBy.size() < level.objects().size()) {
                return new ClickOutcome.Found(object, playerId);
            }
            return new ClickOutcome.RoundOver(object, playerId, finish(RoundEnd.CLEARED, now));
        }
        cooldownUntil.put(playerId, now.plus(WRONG_CLICK_COOLDOWN));
        return new ClickOutcome.Miss(point, WRONG_CLICK_COOLDOWN);
    }

    /** Any player may ask, and the whole room shares the hints. */
    public HintResult hint() {
        if (!isRunning(clock.instant())) return new HintResult.NotPlaying();
        if (hintsLeft() == 0) return new HintResult.NoneLeft();

        List<HiddenObject> unfound = unfound();
        HiddenObject object = unfound.stream()
                .filter(candidate -> !hinted.contains(candidate.slug()))
                .findFirst().orElse(unfound.getFirst());
        hinted.add(object.slug());
        return new HintResult.Hinted(object, hintArea(object.region().center()), hintsLeft());
    }

    private static Rect hintArea(Point center) {
        double size = 1.0 / HINT_GRID;
        int column = Math.min((int) (center.x() * HINT_GRID), HINT_GRID - 1);
        int row = Math.min((int) (center.y() * HINT_GRID), HINT_GRID - 1);
        return new Rect(column * size, row * size, size, size);
    }

    private int hintsLeft() {
        return HINTS_PER_LEVEL - hinted.size();
    }

    public GiveUpResult giveUp(String playerId) {
        if (!playerId.equals(hostId())) return new GiveUpResult.NotHost();
        Instant now = clock.instant();
        if (!isRunning(now)) return new GiveUpResult.NotPlaying();
        return new GiveUpResult.Ended(finish(RoundEnd.GIVEN_UP, now));
    }

    /** Ends the round if its time has run out. Empty if there was nothing to end, so it's safe to call at any time. */
    public Optional<RoundResult> endIfTimeUp() {
        if (state != RoomState.PLAYING || isRunning(clock.instant())) return Optional.empty();
        return Optional.of(finish(RoundEnd.TIME_UP, deadline)); // the deadline, not now: we may notice a little late
    }

    public RoomView view() {
        List<RoomView.PlayerView> list = new ArrayList<>();
        for (Player p : players.values()) {
            list.add(new RoomView.PlayerView(p, connections.containsKey(p.id())));
        }
        return new RoomView(code, solo, state, hostId(), List.copyOf(list), level, mode, timeLeft(),
                Map.copyOf(foundBy), hintsLeft(), result);
    }

    private String hostId() {
        for (String id : players.keySet()) {
            if (connections.containsKey(id)) return id;
        }
        return null;
    }

    public boolean isHost(String playerId) {
        return playerId.equals(hostId());
    }

    /** False from the deadline on, even before {@link #endIfTimeUp} has run: a late click must not count. */
    private boolean isRunning(Instant now) {
        return state == RoomState.PLAYING && (deadline == null || now.isBefore(deadline));
    }

    private RoundResult finish(RoundEnd end, Instant endedAt) {
        state = RoomState.FINISHED;
        result = new RoundResult(end, Duration.between(startedAt, endedAt), countByPlayer(), unfound());
        return result;
    }

    private List<HiddenObject> unfound() {
        return level.objects().stream().filter(object -> !foundBy.containsKey(object.slug())).toList();
    }

    private Duration timeLeft() {
        if (state != RoomState.PLAYING || deadline == null) return null;
        Duration left = Duration.between(clock.instant(), deadline);
        return left.isNegative() ? Duration.ZERO : left;
    }

    private Map<String, Integer> countByPlayer() {
        Map<String, Integer> counts = new HashMap<>();
        foundBy.values().forEach(id -> counts.merge(id, 1, Integer::sum));
        return Map.copyOf(counts);
    }
}
