package com.braincell.model;

import java.util.List;

/**
 * @param recommendedVersion lowest version that fixes every known vulnerability, or null
 */
public record DependencyReport(
        String groupId,
        String artifactId,
        String version,
        String scope,
        List<String> modules,
        String latestVersion,
        boolean outdated,
        String recommendedVersion,
        List<VulnerabilityFinding> vulnerabilities
) {}
