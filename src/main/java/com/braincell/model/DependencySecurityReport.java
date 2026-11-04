package com.braincell.model;

import java.util.List;

public record DependencySecurityReport(
        DependencySecuritySummary summary,
        List<DependencyReport> dependencies,
        List<UnverifiableDependency> unverifiable,
        List<String> warnings
) {}
