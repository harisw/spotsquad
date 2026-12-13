package com.hiddenobject.catalog.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface ObjectNameRepository extends JpaRepository<ObjectNameEntity, Long> {

    List<ObjectNameEntity> findByObjectIdInAndLocaleIn(Collection<Long> objectIds, Collection<String> locales);
}