package com.hiddenobject.catalog.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "levels")
class LevelEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String imageUrl;
    private int width;
    private int height;
    private int difficulty;
    private LocalDate featuredOn; // null: never a daily puzzle

    @OneToMany(mappedBy = "level")
    @OrderBy("id")
    private List<LevelObjectEntity> objects = new ArrayList<>();

    protected LevelEntity() {}

    public Long getId() { return id; }
    public String getImageUrl() { return imageUrl; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public int getDifficulty() { return difficulty; }
    public List<LevelObjectEntity> getObjects() { return objects; }
}