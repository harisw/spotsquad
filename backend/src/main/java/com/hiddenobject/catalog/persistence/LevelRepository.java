package com.hiddenobject.catalog.persistence;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

interface LevelRepository extends JpaRepository<LevelEntity, Long> {

    @Query("""
            select l.id from LevelEntity l
            where l.difficulty = :difficulty and (l.featuredOn is null or l.featuredOn < :firstDayOfWeek)
            """)
    List<Long> findRandomPool(int difficulty, LocalDate firstDayOfWeek);

    @Query("select l.id from LevelEntity l where l.featuredOn = :date")
    Optional<Long> findIdByFeaturedOn(LocalDate date);

    /** The theme comes from the bundle's manifest, which only the importer writes. */
    @Query(nativeQuery = true, value = """
            select featured_on as date, difficulty, coalesce(manifest ->> 'theme', slug) as theme from levels
            where featured_on between :from and :to
            order by featured_on desc
            """)
    List<DailyRow> findDailies(LocalDate from, LocalDate to);

    /** Returns the number of rows written: 0 if there is no such level. */
    @Modifying
    @Query(nativeQuery = true, value = """
            insert into level_reports (level_id, player_id, reason)
            select id, :playerId, :reason from levels where id = :levelId
            on conflict (level_id, player_id) do update set reason = excluded.reason, reported_at = now()
            """)
    int saveReport(long levelId, String playerId, String reason);

    interface DailyRow {
        LocalDate getDate();
        int getDifficulty();
        String getTheme();
    }

    // Load the level, its placements and each placement's object in one query.
    @EntityGraph(attributePaths = {"objects", "objects.object"})
    Optional<LevelEntity> findWithObjectsById(Long id);
}