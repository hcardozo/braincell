package com.braincell.service;

import com.braincell.fixtures.ShopFixture;
import com.braincell.model.ProjectAnalysis;
import com.braincell.service.architecture.ArchitectureAnalyzer;
import com.braincell.service.quality.QualityAnalyzer;
import com.braincell.service.score.ScoreCalculator;
import com.braincell.service.view.AnalysisViewBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;

import static com.braincell.fixtures.ShopFixture.securityAnalyzer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;

class ProjectAnalysisServiceTest {

    private final MavenAnalyzerService maven = mock(MavenAnalyzerService.class);
    private final DependencySecurityService dependencySecurity = mock(DependencySecurityService.class);
    private final GitService git = mock(GitService.class);
    private final ProjectAnalysisService service = new ProjectAnalysisService(git,
            new FileInventoryService(), new ProjectDetectorService(), maven, dependencySecurity,
            new ArchitectureAnalyzer(), securityAnalyzer(), new QualityAnalyzer(), new ScoreCalculator(), new AnalysisViewBuilder(), 1, Duration.ofMillis(100));

    @Test
    void rejectsAnalysesWhenTheOnlySlotIsBusy() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(git.withClonedRepository(eq("https://github.com/a/slow"), any(), any())).thenAnswer(invocation -> {
            started.countDown();
            release.await();
            return null;
        });

        Thread first = Thread.ofVirtual().start(() -> {
            try {
                service.analyzeRepository("https://github.com/a/slow", null);
            } catch (Exception ignored) {
            }
        });
        started.await();

        assertThatThrownBy(() -> service.analyzeRepository("https://github.com/a/other", null))
                .isInstanceOf(AnalysisBusyException.class);
        release.countDown();
        first.join();
    }

    @Test
    void analyzesAFolderEndToEndWithoutGit() {
        ProjectAnalysis analysis = service.analyze("https://github.com/example/shop", new ShopFixture().root);

        assertThat(analysis.repository().url()).isEqualTo("https://github.com/example/shop");
        assertThat(analysis.repository().countByExtension()).containsKey(".java");
        assertThat(analysis.project().buildTool()).isEqualTo("unknown");
        assertThat(analysis.project().springBoot()).isTrue();
        assertThat(analysis.architecture().summary().endpoints()).isEqualTo(4);
        assertThat(analysis.views().endpointFlows()).hasSize(1);
        assertThat(analysis.views().dependencies()).isNull();
        assertThat(analysis.security().findings()).isNotEmpty();
        assertThat(analysis.quality()).isNotNull();
        assertThat(analysis.score().score()).isBetween(0, 100);
        assertThat(analysis.score().dimensions()).hasSize(4);
        // no pom.xml in the fixture: nothing is resolved against Maven Central or OSV
        verifyNoInteractions(maven, dependencySecurity);
    }

    @Test
    void stopsAfterTheInventoryForProjectsThatAreNotSpringBoot(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("app/src/main/java/demo"));
        Files.createDirectories(root.resolve("app/src/androidTest/java/demo"));
        Files.writeString(root.resolve("app/build.gradle"), "plugins { id 'com.android.application' }");
        Files.writeString(root.resolve("app/src/main/AndroidManifest.xml"), "<manifest/>");
        Files.writeString(root.resolve("app/src/main/java/demo/MainActivity.java"),
                "package demo; public class MainActivity extends AppCompatActivity {}");
        Files.writeString(root.resolve("app/src/androidTest/java/demo/ExampleTest.java"),
                "package demo; public class ExampleTest {}");

        ProjectAnalysis analysis = service.analyze("https://github.com/example/android", root);

        assertThat(analysis.project().springBoot()).isFalse();
        assertThat(analysis.project().message()).isNotBlank();
        assertThat(analysis.repository().totalFiles()).isEqualTo(4);
        assertThat(analysis.architecture()).isNull();
        assertThat(analysis.security()).isNull();
        assertThat(analysis.quality()).isNull();
        assertThat(analysis.score()).isNull();
        assertThat(analysis.views().endpointFlows()).isEmpty();
    }
}
