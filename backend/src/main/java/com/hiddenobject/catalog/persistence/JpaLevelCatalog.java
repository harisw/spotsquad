package com.hiddenobject.catalog.persistence;

import com.hiddenobject.game.application.LevelCatalog;
import com.hiddenobject.game.domain.DailySummary;
import com.hiddenobject.game.domain.DailyWeek;
import com.hiddenobject.game.domain.Difficulty;
import com.hiddenobject.game.domain.HiddenObject;
import com.hiddenobject.game.domain.Level;
import com.hiddenobject.game.domain.Region;
import io.micrometer.observation.annotation.Observed;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

@Service
class JpaLevelCatalog implements LevelCatalog {
    private static final String FALLBACK_LOCALE = "en";
    private final LevelRepository levels;
    private final ObjectNameRepository names;

    JpaLevelCatalog(LevelRepository levels, ObjectNameRepository names) {
        this.levels = levels;
        this.names = names;
    }

    @Override
    @Observed(name = "level.load", contextualName = "load random level") // a proxy, like @Transactional
    @Transactional(readOnly = true)
    public Optional<Level> findRandomLevel(Difficulty difficulty, LocalDate today, String locale) {
        List<Long> ids = levels.findRandomPool(difficulty.number(), new DailyWeek(today).firstDay());
        if (ids.isEmpty()) return Optional.empty();
        Long id = ids.get(ThreadLocalRandom.current().nextInt(ids.size()));
        return Optional.of(getLevel(id, locale));
    }

    @Override
    @Observed(name = "level.load", contextualName = "load daily level")
    @Transactional(readOnly = true)
    public Optional<Level> findDailyLevel(LocalDate date, String locale) {
        return levels.findIdByFeaturedOn(date).map(id -> getLevel(id, locale));
    }

    @Override
    public List<DailySummary> findDailiesOfWeek(LocalDate today) {
        return levels.findDailies(new DailyWeek(today).firstDay(), today).stream()
                .map(row -> new DailySummary(row.getDate(), new Difficulty(row.getDifficulty()), row.getTheme()))
                .toList();
    }

    private Level getLevel(Long id, String locale) {
        LevelEntity entity = levels.findWithObjectsById(id).orElseThrow();

        List<Long> objectIds = entity.getObjects().stream().map(lo -> lo.getObject().getId()).toList();
        Map<Long, String> nameById = new HashMap<>();
        for (ObjectNameEntity n : names.findByObjectIdInAndLocaleIn(objectIds, List.of(locale, FALLBACK_LOCALE))) {
            if (n.getLocale().equals(locale)) {
                nameById.put(n.getObjectId(), n.getName());
            } else {
                nameById.putIfAbsent(n.getObjectId(), n.getName());
            }
        }
        return toDomain(entity, nameById);
    }

    private static Level toDomain(LevelEntity e, Map<Long, String> nameById) {
        List<HiddenObject> objects = e.getObjects().stream()
                .map(lo -> {
                    ObjectEntity o = lo.getObject();
                    return new HiddenObject(
                            o.getSlug(),
                            nameById.getOrDefault(o.getId(), o.getSlug()),
                            Region.of(lo.getShape(), lo.getX(), lo.getY(), lo.getW(), lo.getH())
                    );
                    })
                .toList();
        return new Level(e.getId(), e.getImageUrl(), e.getWidth(), e.getHeight(),
                new Difficulty(e.getDifficulty()), objects);
    }
}
