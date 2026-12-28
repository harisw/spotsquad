package com.hiddenobject.catalog.importer;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What curation may know and decide about levels in the catalog: which are there, what players report about them,
 * which is a day's puzzle, and what their objects mean.
 */
@Service
public class PublishedLevels {
    /** @param theme the slug for a level from before manifests were kept */
    public record PublishedLevel(String slug, String imageUrl, int width, int height, int difficulty, String theme,
                                 @Nullable LocalDate featuredOn, int reportCount) {}

    public record Report(String reason, LocalDate reportedOn) {}

    public record ReportedLevel(String slug, String imageUrl, String reason, LocalDate reportedOn) {}

    /** @param meaning null if nobody has written one: then the game shows no button for it */
    public record ObjectMeaning(String slug, String name, @Nullable String meaning) {}

    /** The box around an object, in fractions of the picture. An ellipse fills its box. */
    public record PlacedObject(String name, boolean ellipse, double x, double y, double w, double h) {}

    public record SolvedLevel(PublishedLevel level, List<PlacedObject> placedObjects) {}

    private final JdbcClient jdbc;

    PublishedLevels(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Newest first. */
    public List<SolvedLevel> findAll() {
        return findSolved("true", Map.of());
    }

    public Optional<SolvedLevel> find(String slug) {
        return findSolved("l.slug = :slug", Map.of("slug", slug)).stream().findFirst();
    }

    private List<SolvedLevel> findSolved(String condition, Map<String, ?> params) {
        Map<PublishedLevel, List<PlacedObject>> objectsByLevel = new LinkedHashMap<>();
        jdbc.sql("""
                        select l.slug, l.image_url, l.width, l.height, l.difficulty, l.featured_on,
                               coalesce(l.manifest ->> 'theme', l.slug) as theme,
                               (select count(*) from level_reports r where r.level_id = l.id) as report_count,
                               coalesce(n.name, o.slug) as name, lo.shape, lo.x, lo.y, lo.w, lo.h
                        from levels l
                        join level_objects lo on lo.level_id = l.id
                        join objects o on o.id = lo.object_id
                        left join object_names n on n.object_id = o.id and n.locale = 'en'
                        where %s
                        order by l.id desc, name
                        """.formatted(condition))
                .params(params)
                .query(row -> {
                    var level = new PublishedLevel(row.getString("slug"), row.getString("image_url"),
                            row.getInt("width"), row.getInt("height"), row.getInt("difficulty"), row.getString("theme"),
                            row.getObject("featured_on", LocalDate.class), row.getInt("report_count"));
                    objectsByLevel.computeIfAbsent(level, added -> new ArrayList<>()).add(new PlacedObject(row.getString("name"),
                            row.getString("shape").equals("ELLIPSE"), row.getDouble("x"), row.getDouble("y"),
                            row.getDouble("w"), row.getDouble("h")));
                });
        return objectsByLevel.entrySet().stream().map(entry -> new SolvedLevel(entry.getKey(), entry.getValue())).toList();
    }

    /** Newest first. */
    public List<Report> findReports(String slug) {
        return jdbc.sql("""
                        select r.reason, r.reported_at::date as reported_on
                        from level_reports r join levels l on l.id = r.level_id
                        where l.slug = :slug
                        order by r.reported_at desc
                        """)
                .param("slug", slug).query(Report.class).list();
    }

    /** One for each report, newest first. */
    public List<ReportedLevel> findAllReports() {
        return jdbc.sql("""
                        select l.slug, l.image_url, r.reason, r.reported_at::date as reported_on
                        from level_reports r join levels l on l.id = r.level_id
                        order by r.reported_at desc
                        """)
                .query(ReportedLevel.class).list();
    }

    /** Also those of objects that no level has yet. The ones without a meaning come first. */
    public List<ObjectMeaning> findMeanings() {
        return jdbc.sql("""
                        select slug, coalesce(n.name, slug) as name, m.meaning
                        from objects o
                        full join object_meanings m using (slug)
                        left join object_names n on n.object_id = o.id and n.locale = 'en'
                        order by m.meaning is not null, name
                        """)
                .query(ObjectMeaning.class).list();
    }

    /** Returns false if there is no such object. */
    public boolean saveMeaning(String slug, String meaning) {
        return jdbc.sql("""
                        insert into object_meanings (slug, meaning)
                        select slug, :meaning
                        from (select slug from objects union select slug from object_meanings) known
                        where slug = :slug
                        on conflict (slug) do update set meaning = excluded.meaning
                        """)
                .param("slug", slug).param("meaning", meaning).update() == 1;
    }

    /** Placements and reports go with a level. Its objects stay: other levels use them. */
    public void delete(Collection<String> slugs) {
        if (slugs.isEmpty()) return;
        jdbc.sql("delete from levels where slug in (:slugs)").param("slugs", slugs).update();
    }

    /** Those of the slugs that are in the catalog. */
    public Set<String> findExisting(Collection<String> slugs) {
        if (slugs.isEmpty()) return Set.of();
        return jdbc.sql("select slug from levels where slug in (:slugs)").param("slugs", slugs)
                .query(String.class).set();
    }

    /** Makes a level the puzzle of a day, unless the day already has one or the level has another day. */
    public void feature(String slug, LocalDate date) {
        jdbc.sql("""
                        update levels set featured_on = :date
                        where slug = :slug and featured_on is null
                          and not exists (select 1 from levels where featured_on = :date)
                        """)
                .param("slug", slug).param("date", date).update();
    }

    public Optional<LocalDate> findFeaturedDate(String slug) {
        return jdbc.sql("select featured_on from levels where slug = :slug and featured_on is not null")
                .param("slug", slug).query(LocalDate.class).optional();
    }

    public boolean hasDaily(LocalDate date) {
        return findDailyTheme(date).isPresent();
    }

    public Optional<String> findDailyTheme(LocalDate date) {
        return jdbc.sql("select coalesce(manifest ->> 'theme', slug) from levels where featured_on = :date")
                .param("date", date).query(String.class).optional();
    }
}
