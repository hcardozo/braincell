package com.braincell.model;

import java.util.List;

public record MavenModule(
        String path,
        String groupId,
        String artifactId,
        String version,
        String packaging,
        String parent,
        String springBootVersion,
        List<String> modules,
        List<DependencyInfo> dependencies,
        List<String> warnings
) {}
