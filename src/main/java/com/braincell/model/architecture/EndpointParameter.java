package com.braincell.model.architecture;

/**
 * @param source PATH, QUERY, BODY, HEADER or MODEL
 */
public record EndpointParameter(
        String name,
        String type,
        String source
) {}
