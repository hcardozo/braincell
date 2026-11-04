package com.braincell.model;

public record UnverifiableDependency(
        String coordinates,
        String version,
        String module,
        String reason
) {}
