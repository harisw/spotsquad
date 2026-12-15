package com.hiddenobject.catalog.persistence;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

interface LevelRepository extends JpaRepository<LevelEntity, Long> {

    @Query("select l.id from LevelEntity l where l.difficulty = :difficulty")
    List<Long> findIdsByDifficulty(int difficulty);

    // Load the level, its placements and each placement's object in one query.
    @EntityGraph(attributePaths = {"objects", "objects.object"})
    Optional<LevelEntity> findWithObjectsById(Long id);
}