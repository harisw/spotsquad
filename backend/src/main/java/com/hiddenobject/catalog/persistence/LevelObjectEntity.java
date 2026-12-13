package com.hiddenobject.catalog.persistence;

import com.hiddenobject.game.domain.Region;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "level_objects")
public class LevelObjectEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "level_id")
    private LevelEntity level;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "object_id")
    private ObjectEntity object;

    @Enumerated(EnumType.STRING)
    private Region.Shape shape;

    private double x;
    private double y;
    private double w;
    private double h;

    protected LevelObjectEntity() {}

    public ObjectEntity getObject() { return object; }
    public Region.Shape getShape() { return shape; }
    public double getX() { return x; }
    public double getY() { return y; }
    public double getW() { return w; }
    public double getH() { return h; }
}
