package com.braincell.model.architecture;

import java.util.Map;

public record ArchitectureSummary(
        int javaFiles,
        int components,
        Map<ComponentKind, Integer> componentsByKind,
        int endpoints,
        int entities,
        int repositories,
        int parseErrors
) {}
