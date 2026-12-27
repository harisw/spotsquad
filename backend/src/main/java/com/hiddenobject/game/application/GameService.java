package com.hiddenobject.game.application;

import com.hiddenobject.game.GameProperties;
import com.hiddenobject.game.domain.ClickOutcome;
import com.hiddenobject.game.domain.LastSevenDays;
import com.hiddenobject.game.domain.DisconnectResult;
import com.hiddenobject.game.domain.GameMode;
import com.hiddenobject.game.domain.GiveUpResult;
import com.hiddenobject.game.domain.HintResult;
import com.hiddenobject.game.domain.JoinResult;
import com.hiddenobject.game.domain.Level;
import com.hiddenobject.game.domain.LevelChoice;
import com.hiddenobject.game.domain.Player;
import com.hiddenobject.game.domain.Point;
import com.hiddenobject.game.domain.Room;
import com.hiddenobject.game.domain.StartResult;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The game's use cases. Each one returns a domain result; turning it into a message
 * and deciding who receives it is the adapter's job.
 */
@Service
public class GameService {
    private static final Logger log = LoggerFactory.getLogger(GameService.class);

    private final RoomStore rooms;
    private final LevelCatalog levels;
    private final GameProperties properties;
    private final Clock clock;
    private final ObservationRegistry observations;

    GameService(RoomStore rooms, LevelCatalog levels, GameProperties properties,
                Clock clock, ObservationRegistry observations) {
        this.rooms = rooms;
        this.levels = levels;
        this.properties = properties;
        this.clock = clock;
        this.observations = observations;
    }

    /** @param solo nobody but the first player can join */
    public String createRoom(boolean solo) {
        return rooms.create(solo);
    }

    /** Empty if there is no such room, or it expired. The same holds for every command below. */
    public Optional<JoinResult> join(String code, Player player) {
        return rooms.update(code, room -> room.join(player));
    }

    public Optional<StartResult> start(String code, String playerId, LevelChoice choice, GameMode mode) {
        Optional<Boolean> isHost = rooms.read(code, room -> room.isHost(playerId));
        if (isHost.isEmpty()) return Optional.empty();
        if (!isHost.get()) return Optional.of(new StartResult.NotHost()); // cheap check first: non-hosts cause no database work
        // I/O, outside the room's update
        Optional<Level> level = findLevel(choice);
        if (level.isEmpty()) {
            return Optional.of(switch (choice) {
                case LevelChoice.Random _ -> new StartResult.NoLevel();
                case LevelChoice.Daily _ -> new StartResult.NoDaily();
            });
        }
        return rooms.update(code, room -> room.start(playerId, level.get(), mode)); // re-checked: the host may have left meanwhile
    }

    private Optional<Level> findLevel(LevelChoice choice) {
        String locale = properties.defaultLocale();
        return switch (choice) {
            case LevelChoice.Random(var difficulty) -> levels.findRandomLevel(difficulty, today(), locale);
            case LevelChoice.Daily(var date) when new LastSevenDays(today()).contains(date) -> levels.findDailyLevel(date, locale);
            case LevelChoice.Daily _ -> Optional.empty();
        };
    }

    public WeekOfDailies getDailiesOfThisWeek() {
        LocalDate today = today();
        return new WeekOfDailies(today, levels.findDailiesOfWeek(today));
    }

    public Optional<ClickOutcome> click(String code, String playerId, Point point) {
        return Observation.createNotStarted("game.room.click", observations)
                .contextualName("room click (includes load, save and retries)")
                .observe(() -> rooms.update(code, room -> room.click(playerId, point)));
    }

    public Optional<HintResult> hint(String code) {
        return rooms.update(code, Room::hint);
    }

    /** False if there is no such level (any more). */
    public boolean reportLevel(long levelId, String playerId, String reason) {
        return levels.report(levelId, playerId, reason);
    }

    public Optional<GiveUpResult> giveUp(String code, String playerId) {
        return rooms.update(code, room -> room.giveUp(playerId));
    }

    /** Every replica calls this, but only the one that ends a round gets it back. */
    public List<EndedRound> endExpiredRounds() {
        List<EndedRound> ended = new ArrayList<>();
        for (String code : rooms.findCodesPastDeadline(clock.instant())) {
            try {
                rooms.update(code, Room::endIfTimeUp).flatMap(result -> result)
                        .ifPresent(result -> ended.add(new EndedRound(code, result)));
            } catch (RuntimeException e) {
                log.warn("Could not end the round in room {}, the next sweep tries again", code, e);
            }
        }
        return ended;
    }

    public Optional<DisconnectResult> leave(String code, String playerId) {
        return rooms.update(code, room -> room.disconnect(playerId));
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), properties.daily().zone());
    }
}
