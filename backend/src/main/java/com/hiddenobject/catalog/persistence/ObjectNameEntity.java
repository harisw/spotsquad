package com.hiddenobject.catalog.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "object_names")
public class ObjectNameEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long objectId; // a plain column: the database enforces the foreign key
    private String locale;
    private String name;

    protected ObjectNameEntity() {}

    public Long getObjectId() { return objectId; }
    public String getLocale() { return locale; }
    public String getName() { return name; }
}
