package com.hiddenobject.catalog.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "object_meanings")
class ObjectMeaningEntity {
    @Id
    private String slug;

    private String meaning;

    protected ObjectMeaningEntity() {}

    public String getSlug() { return slug; }
    public String getMeaning() { return meaning; }
}
