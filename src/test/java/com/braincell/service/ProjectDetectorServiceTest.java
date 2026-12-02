package com.braincell.service;

import com.braincell.model.ProjectDetection;
import com.braincell.service.source.JavaSourceIndex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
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
    void recognizesTheDifferentWaysOfBootstrappingSpringBoot() {
        List<String> applications = List.of(
                "package demo; @SpringBootApplication public class App {}",
                "package demo; @org.springframework.boot.autoconfigure.EnableAutoConfiguration public class App {}",
                // WebGoat: no @SpringBootApplication, started with a builder
                """
                package demo;
                public class Start {
                    public static void main(String[] args) {
                        new SpringApplicationBuilder().parent(ParentConfig.class).run(args);
                    }
                }
                """,
                "package demo; public class Start { void main(String[] a) { SpringApplication.run(Start.class, a); } }",
                "package demo; import org.springframework.boot.context.properties.ConfigurationProperties; class Props {}");
        for (String source : applications) {
            ProjectDetection detection = detector.identify(detector.detect(List.of("pom.xml")),
                    JavaSourceIndex.fromSources(Map.of("App.java", source)));

            assertThat(detection.springBoot()).as(source).isTrue();
            assertThat(detection.message()).isNull();
        }
    }

    @Test
    void readsFilesThatAreNotUtf8(@TempDir Path root) throws Exception {
        String source = "package demo; // configuración\n@SpringBootApplication public class App {}";
        Files.write(root.resolve("App.java"), source.getBytes(StandardCharsets.ISO_8859_1));

        assertThat(detector.mayBeSpringBoot(root, List.of("App.java"))).isTrue();
        assertThat(JavaSourceIndex.build(root, List.of("App.java")).types()).hasSize(1);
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
