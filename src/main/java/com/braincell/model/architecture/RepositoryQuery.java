package com.braincell.model.architecture;

/**
 * @param kind  JPQL, NATIVE, DERIVED (from the method name) or CUSTOM (default/custom implementation)
 * @param query query text for JPQL and NATIVE
 */
public record RepositoryQuery(
        String methodId,
        String method,
        String kind,
        String query,
        boolean modifying
) {}
