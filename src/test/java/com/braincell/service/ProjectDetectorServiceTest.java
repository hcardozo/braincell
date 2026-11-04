package com.braincell.service;

import com.braincell.model.ProjectDetection;
import com.braincell.service.source.JavaSourceIndex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ProjectDetectorServiceTest {

    private final ProjectDetectorService detector = new ProjectDetectorService();

    @Test
    void detectsMultiModuleMavenProjectIgnoringFixtures() {
        ProjectDetection detection = detector.detect(List.of(
                "module-b/pom.xml",
                "pom.xml",
                "module-a/pom.xml",
                "module-a/src/test/resources/pom.xml",
                "target/classes/pom.xml",
                "README.md"));

        assertThat(detection.buildTool()).isEqualTo("maven");
        assertThat(detection.pomFiles()).containsExactly("pom.xml", "module-a/pom.xml", "module-b/pom.xml");
        assertThat(detection.multiModule()).isTrue();
    }

    @Test
    void detectsGradleAndUnknownProjects() {
        assertThat(detector.detect(List.of("build.gradle.kts", "settings.gradle.kts")).buildTool()).isEqualTo("gradle");
        assertThat(detector.detect(List.of("index.js")).buildTool()).isEqualTo("unknown");
    }

    @Test
    void recognizesSpringBootApplicationsByTheirMainClass() {
        for (String annotation : List.of("@SpringBootApplication", "@org.springframework.boot.autoconfigure.EnableAutoConfiguration")) {
            JavaSourceIndex sources = JavaSourceIndex.fromSources(Map.of("App.java",
                    "package demo; " + annotation + " public class App {}"));

            ProjectDetection detection = detector.identify(detector.detect(List.of("pom.xml")), sources);

            assertThat(detection.springBoot()).as(annotation).isTrue();
            assertThat(detection.message()).isNull();
        }
    }

    @Test
    void skipsParsingWhenNoFileMentionsTheAnnotation(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("Lib.java"), "package demo; public class Lib {}");
        assertThat(detector.mayBeSpringBoot(root, List.of("Lib.java"))).isFalse();

        Files.writeString(root.resolve("App.java"), "package demo; @SpringBootApplication public class App {}");
        assertThat(detector.mayBeSpringBoot(root, List.of("Lib.java", "App.java"))).isTrue();
    }

    @Test
    void reportsEverythingElseAsNotSpringBoot() {
        for (Map<String, String> sources : List.of(
                Map.of("Helper.java", "package demo; @Component public class Helper {}"),
                Map.of("MainActivity.java", "package demo; public class MainActivity extends AppCompatActivity {}"),
                Map.<String, String>of())) {
            ProjectDetection detection = detector.identify(detector.detect(List.of()), JavaSourceIndex.fromSources(sources));

            assertThat(detection.springBoot()).isFalse();
            assertThat(detection.message()).isEqualTo(ProjectDetectorService.NOT_SPRING_BOOT);
        }
    }
}
