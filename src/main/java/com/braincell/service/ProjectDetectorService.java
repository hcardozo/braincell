package com.braincell.service;

import com.braincell.model.ProjectDetection;
import com.braincell.service.architecture.Annotations;
import com.braincell.service.source.JavaSourceIndex;
import com.braincell.service.source.SourceFiles;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import org.springframework.stereotype.Service;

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

    // Applications bootstrap Spring Boot in different ways (WebGoat uses SpringApplicationBuilder and
    // @EnableAutoConfiguration, without @SpringBootApplication), so any of these counts
    private static final Set<String> SPRING_BOOT_ANNOTATIONS = Set.of(
            "SpringBootApplication", "EnableAutoConfiguration", "SpringBootConfiguration");
    private static final Set<String> SPRING_BOOT_BOOTSTRAP = Set.of("SpringApplication", "SpringApplicationBuilder");
    private static final String SPRING_BOOT_PACKAGE = "org.springframework.boot";

    static final String NOT_SPRING_BOOT = "El repositorio no es una aplicación Spring Boot: su código Java no usa"
            + " Spring Boot. BrainCell solo analiza aplicaciones Spring Boot.";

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
     * The project is a Spring Boot application when its Java code uses Spring Boot: one of its
     * bootstrap annotations, SpringApplication / SpringApplicationBuilder, or any org.springframework.boot import.
     */
    public ProjectDetection identify(ProjectDetection detection, JavaSourceIndex sources) {
        boolean annotated = sources.types().stream()
                .anyMatch(t -> Annotations.simpleNames(t.declaration()).stream().anyMatch(SPRING_BOOT_ANNOTATIONS::contains));
        boolean usesSpringBoot = sources.units().values().stream()
                .anyMatch(unit -> unit.getImports().stream()
                        .anyMatch(i -> i.getNameAsString().startsWith(SPRING_BOOT_PACKAGE))
                        || unit.findAll(MethodCallExpr.class).stream()
                        .anyMatch(c -> c.getScope().map(s -> SPRING_BOOT_BOOTSTRAP.contains(s.toString())).orElse(false))
                        || unit.findAll(ObjectCreationExpr.class).stream()
                        .anyMatch(c -> SPRING_BOOT_BOOTSTRAP.contains(c.getType().getNameAsString())));
        return withSpringBoot(detection, annotated || usesSpringBoot);
    }

    /**
     * Cheap text check done before parsing: when no file even mentions Spring Boot, the project cannot
     * be a Spring Boot application and parsing thousands of files (e.g. a large library) is skipped.
     */
    public boolean mayBeSpringBoot(Path root, List<String> javaFiles) {
        for (String file : javaFiles) {
            String source = SourceFiles.read(root.resolve(file));
            if (source != null && (source.contains(SPRING_BOOT_PACKAGE)
                    || SPRING_BOOT_ANNOTATIONS.stream().anyMatch(source::contains)
                    || SPRING_BOOT_BOOTSTRAP.stream().anyMatch(source::contains))) {
                return true;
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
