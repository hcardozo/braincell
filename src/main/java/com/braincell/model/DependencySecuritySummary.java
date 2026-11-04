package com.braincell.model;

import java.util.Map;

public record DependencySecuritySummary(
        int analyzedDependencies,
        int vulnerableDependencies,
        int totalVulnerabilities,
        int outdatedDependencies,
        int unverifiableDependencies,
        Map<String, Integer> vulnerabilitiesBySeverity
) {}
