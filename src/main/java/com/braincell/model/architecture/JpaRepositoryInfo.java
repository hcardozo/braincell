package com.braincell.model.architecture;

import java.util.List;

/**
 * @param entityId       resolved project entity, or null when it could not be resolved
 * @param entityType     entity type as written in the generics
 * @param baseInterface  Spring Data interface it extends, e.g. JpaRepository
 */
public record JpaRepositoryInfo(
        String componentId,
        String entityId,
        String entityType,
        String idType,
        String baseInterface,
        List<RepositoryQuery> queries
) {}
