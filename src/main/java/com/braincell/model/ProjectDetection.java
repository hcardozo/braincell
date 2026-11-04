package com.braincell.model;

import java.util.List;

/**
 * @param buildTool  "maven", "gradle", "maven+gradle" or "unknown"
 * @param pomFiles   pom.xml files found in the repository, root first
 * @param springBoot true when a @SpringBootApplication class exists; only then is the project fully analyzed
 * @param message    explanation for the user when the project is not a Spring Boot application
 */
public record ProjectDetection(
        String buildTool,
        List<String> pomFiles,
        List<String> gradleFiles,
        boolean multiModule,
        boolean springBoot,
        String message
) {}
