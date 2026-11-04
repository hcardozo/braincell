package com.braincell.service;

import com.braincell.model.ProjectDetection;
import com.braincell.service.architecture.Annotations;
import com.braincell.service.source.JavaSourceIndex;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

@Service
public class ProjectDetectorService {

    // Build files inside these folders are fixtures or build output, not real modules
    private static final Set<String> IGNORED_SEGMENTS = Set.of("src", "target", "build", "node_modules", ".mvn");

    private static final Set<String> GRADLE_FILES = Set.of(
            "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts");

    // Every Spring Boot application has a main class with one of these
    private static final Set<String> SPRING_BOOT_ANNOTATIONS = Set.of("SpringBootApplication", "EnableAutoConfiguration");

    static final String NOT_SPRING_BOOT = "El repositorio no es una aplicación Spring Boot: no tiene una clase"
            + " anotada con @SpringBootApplication. BrainCell solo analiza aplicaciones Spring Boot.";

    public ProjectDetection detect(List<String> filePaths) {
        List<String> pomFiles = filePaths.stream()
                .filter(path -> fileName(path).equals("pom.xml"))
                .filter(this::isModuleFile)
                .sorted(Comparator.comparingInt((String path) -> path.split("/").length)
                        .thenComparing(Comparator.naturalOrder()))
                .toList();

        List<String> gradleFiles = filePaths.stream()
                .filter(path -> GRADLE_FILES.contains(fileName(path)))
                .filter(this::isModuleFile)
                .sorted()
                .toList();

        String buildTool;
        if (!pomFiles.isEmpty() && !gradleFiles.isEmpty()) {
            buildTool = "maven+gradle";
        } else if (!pomFiles.isEmpty()) {
            buildTool = "maven";
        } else if (!gradleFiles.isEmpty()) {
            buildTool = "gradle";
        } else {
            buildTool = "unknown";
        }

        return new ProjectDetection(buildTool, pomFiles, gradleFiles, pomFiles.size() > 1, false, null);
    }

    /**
     * A Spring Boot application always has a class annotated with @SpringBootApplication
     * (or @EnableAutoConfiguration); without it the project is not analyzed.
     */
    public ProjectDetection identify(ProjectDetection detection, JavaSourceIndex sources) {
        boolean springBoot = sources.types().stream()
                .anyMatch(t -> Annotations.simpleNames(t.declaration()).stream().anyMatch(SPRING_BOOT_ANNOTATIONS::contains));
        return withSpringBoot(detection, springBoot);
    }

    /**
     * Cheap text check done before parsing: when no file even mentions the annotations, the project
     * cannot be a Spring Boot application and parsing thousands of files (e.g. a large library) is skipped.
     */
    public boolean mayBeSpringBoot(Path root, List<String> javaFiles) {
        for (String file : javaFiles) {
            try {
                String source = Files.readString(root.resolve(file));
                if (SPRING_BOOT_ANNOTATIONS.stream().anyMatch(source::contains)) {
                    return true;
                }
            } catch (Exception e) {
                // unreadable files are reported later by the parser
            }
        }
        return false;
    }

    public ProjectDetection withSpringBoot(ProjectDetection detection, boolean springBoot) {
        return new ProjectDetection(detection.buildTool(), detection.pomFiles(), detection.gradleFiles(),
                detection.multiModule(), springBoot, springBoot ? null : NOT_SPRING_BOOT);
    }

    private boolean isModuleFile(String path) {
        String[] segments = path.split("/");
        for (int i = 0; i < segments.length - 1; i++) {
            if (IGNORED_SEGMENTS.contains(segments[i])) {
                return false;
            }
        }
        return true;
    }

    private String fileName(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }
}
