package com.braincell.model.architecture;

/**
 * Edge between two project types, meant for graphs.
 *
 * @param type  INJECTS, CALLS, IMPLEMENTS, MANAGES_ENTITY, ASSOCIATION or EXTENDS
 * @param count number of occurrences (method calls for CALLS)
 */
public record Relation(
        String from,
        String to,
        String type,
        int count
) {}
