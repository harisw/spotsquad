package com.hiddenobject.catalog.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "objects")
public class ObjectEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String slug;
    private String promptLabel;

    protected ObjectEntity() {}

    public Long getId() { return id; }
    public String getSlug() { return slug; }
    public String getPromptLabel() { return promptLabel; }
}
