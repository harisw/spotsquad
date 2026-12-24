package com.hiddenobject.catalog.persistence;

import com.hiddenobject.game.application.LevelCatalog;
import com.hiddenobject.game.domain.DailySummary;
import com.hiddenobject.game.domain.LastSevenDays;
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
    @Observed(name = "level.load", contextualName = "load random level")
    @Transactional(readOnly = true)
    public Optional<Level> findRandomLevel(Difficulty difficulty, LocalDate today, String locale) {
        List<Long> ids = levels.findRandomPool(difficulty.number(), new LastSevenDays(today).firstDay());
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
        return levels.findDailies(new LastSevenDays(today).firstDay(), today).stream()
                .map(row -> new DailySummary(row.getDate(), new Difficulty(row.getDifficulty()), row.getTheme()))
                .toList();
    }

    private Level getLevel(Long id, String locale) {
        LevelEntity level = levels.findWithObjectsById(id).orElseThrow();
        List<Long> objectIds = level.getObjects().stream().map(placement -> placement.getObject().getId()).toList();
        return toDomain(level, findObjectNames(objectIds, locale));
    }

    private Map<Long, String> findObjectNames(List<Long> objectIds, String locale) {
        Map<Long, String> nameById = new HashMap<>();
        for (ObjectNameEntity objectName : names.findByObjectIdInAndLocaleIn(objectIds, List.of(locale, FALLBACK_LOCALE))) {
            boolean isFallback = !objectName.getLocale().equals(locale);
            if (isFallback) nameById.putIfAbsent(objectName.getObjectId(), objectName.getName());
            else nameById.put(objectName.getObjectId(), objectName.getName());
        }
        return nameById;
    }

    private static Level toDomain(LevelEntity level, Map<Long, String> nameById) {
        List<HiddenObject> objects = level.getObjects().stream()
                .map(placement -> toDomain(placement, nameById))
                .toList();
        return new Level(level.getId(), level.getImageUrl(), level.getWidth(), level.getHeight(),
                new Difficulty(level.getDifficulty()), objects);
    }

    private static HiddenObject toDomain(LevelObjectEntity placement, Map<Long, String> nameById) {
        ObjectEntity object = placement.getObject();
        String name = nameById.getOrDefault(object.getId(), object.getSlug());
        Region region = Region.of(placement.getShape(), placement.getX(), placement.getY(), placement.getW(), placement.getH());
        return new HiddenObject(object.getSlug(), name, region);
    }
}
