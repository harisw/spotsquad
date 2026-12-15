package com.hiddenobject.catalog.importer;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;

/** What curation may know and decide about levels in the catalog: which are there, and which is a day's puzzle. */
@Service
public class PublishedLevels {
    private final JdbcClient jdbc;

    PublishedLevels(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Those of the slugs that are in the catalog. */
    public Set<String> among(Collection<String> slugs) {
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

    public Optional<LocalDate> featuredOn(String slug) {
        return jdbc.sql("select featured_on from levels where slug = :slug and featured_on is not null")
                .param("slug", slug).query(LocalDate.class).optional();
    }

    /** The theme of a day's puzzle. Empty when the day has none. */
    public Optional<String> dailyTheme(LocalDate date) {
        return jdbc.sql("select coalesce(manifest ->> 'theme', slug) from levels where featured_on = :date")
                .param("date", date).query(String.class).optional();
    }
}
