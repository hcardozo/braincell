package com.braincell.model.view;

import java.util.List;

/**
 * @param endpoints endpoints whose flow reaches the entity
 */
public record EntityUsage(
        String entityId,
        List<String> repositories,
        List<String> endpoints
) {}
