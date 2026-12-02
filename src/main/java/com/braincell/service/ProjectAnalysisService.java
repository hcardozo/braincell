package com.braincell.service;

import com.braincell.model.*;
import com.braincell.model.architecture.ArchitectureModel;
import com.braincell.model.quality.QualityReport;
import com.braincell.model.score.BrainCellScore;
import com.braincell.model.security.SecurityReport;
import com.braincell.model.view.AnalysisViews;
import com.braincell.model.view.DependenciesView;
import com.braincell.service.architecture.ArchitectureAnalyzer;
import com.braincell.service.quality.QualityAnalyzer;
import com.braincell.service.score.ScoreCalculator;
import com.braincell.service.security.SecurityAnalyzerService;
import com.braincell.service.security.SecurityContext;
import com.braincell.service.source.ConfigIndex;
import com.braincell.service.source.JavaSourceIndex;
import com.braincell.service.source.OpenApiSpecs;
import com.braincell.service.view.AnalysisViewBuilder;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Runs every analyzer over a project folder. Each Java and configuration file is parsed once
 * and shared by the analyzers.
 */
@Service
public class ProjectAnalysisService {

    private final GitService gitService;
    private final FileInventoryService fileInventoryService;
    private final ProjectDetectorService projectDetectorService;
    private final MavenAnalyzerService mavenAnalyzerService;
    private final DependencySecurityService dependencySecurityService;
    private final ArchitectureAnalyzer architectureAnalyzer;
    private final SecurityAnalyzerService securityAnalyzerService;
    private final QualityAnalyzer qualityAnalyzer;
    private final ScoreCalculator scoreCalculator;
    private final AnalysisViewBuilder viewBuilder;
    private final Semaphore analysisSlots;
    private final Duration queueTimeout;

    public ProjectAnalysisService(GitService gitService,
                                  FileInventoryService fileInventoryService,
                                  ProjectDetectorService projectDetectorService,
                                  MavenAnalyzerService mavenAnalyzerService,
                                  DependencySecurityService dependencySecurityService,
                                  ArchitectureAnalyzer architectureAnalyzer,
                                  SecurityAnalyzerService securityAnalyzerService,
                                  QualityAnalyzer qualityAnalyzer,
                                  ScoreCalculator scoreCalculator,
                                  AnalysisViewBuilder viewBuilder,
                                  @Value("${braincell.analysis.max-concurrent:1}") int maxConcurrent,
                                  @Value("${braincell.analysis.queue-timeout:60s}") Duration queueTimeout) {
        this.analysisSlots = new Semaphore(maxConcurrent, true);
        this.queueTimeout = queueTimeout;
        this.gitService = gitService;
        this.fileInventoryService = fileInventoryService;
        this.projectDetectorService = projectDetectorService;
        this.mavenAnalyzerService = mavenAnalyzerService;
        this.dependencySecurityService = dependencySecurityService;
        this.architectureAnalyzer = architectureAnalyzer;
        this.securityAnalyzerService = securityAnalyzerService;
        this.qualityAnalyzer = qualityAnalyzer;
        this.scoreCalculator = scoreCalculator;
        this.viewBuilder = viewBuilder;
    }

    public ProjectAnalysis analyzeRepository(String repoUrl, String accessToken) throws GitAPIException, IOException {
        boolean acquired;
        try {
            acquired = analysisSlots.tryAcquire(queueTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AnalysisBusyException("Interrupted while waiting for a free analysis slot");
        }
        if (!acquired) {
            throw new AnalysisBusyException("The server is busy with other analyses, try again in a few seconds");
        }
        try {
            return gitService.withClonedRepository(repoUrl, accessToken, root -> analyze(repoUrl, root));
        } finally {
            analysisSlots.release();
        }
    }

    public ProjectAnalysis analyze(String repoUrl, Path root) {
        List<String> files = fileInventoryService.walkFiles(root);
        List<String> warnings = new ArrayList<>();

        ProjectDetection detection = projectDetectorService.detect(files);
        List<MavenModule> modules = detection.pomFiles().isEmpty()
                ? List.of()
                : mavenAnalyzerService.analyze(root, detection.pomFiles());
        DependencySecurityReport dependencySecurity = modules.isEmpty() ? null : dependencySecurityService.analyze(modules);
        if (modules.isEmpty() && !detection.gradleFiles().isEmpty()) {
            warnings.add("Gradle projects are detected but their dependencies are not analyzed yet");
        }

        // Test sources are left out: they are not part of the application and would add noise
        List<String> javaFiles = files.stream()
                .filter(f -> f.endsWith(".java"))
                .filter(f -> !f.contains("src/test/") && !f.contains("src/androidTest/")
                        && !f.contains("/target/") && !f.startsWith("target/"))
                .toList();
        JavaSourceIndex sources = null;
        if (projectDetectorService.mayBeSpringBoot(root, javaFiles)) {
            sources = JavaSourceIndex.build(root, javaFiles);
            detection = projectDetectorService.identify(detection, sources);
        } else {
            detection = projectDetectorService.withSpringBoot(detection, false);
        }
        RepositoryInfo repository = fileInventoryService.inventory(repoUrl, files);
        if (!detection.springBoot()) {
            // only the inventory and the dependency check apply to projects that are not Spring Boot apps
            AnalysisViews views = new AnalysisViews(List.of(), null,
                    modules.isEmpty() ? null : new DependenciesView(modules, dependencySecurity));
            return new ProjectAnalysis(repository, detection, null, null, views, null, null, warnings);
        }

        ConfigIndex config = ConfigIndex.build(root, files);
        warnings.addAll(config.warnings());

        ArchitectureModel architecture = architectureAnalyzer.analyze(sources, OpenApiSpecs.build(root, files));
        SecurityReport security = securityAnalyzerService.analyze(
                new SecurityContext(sources, config, architecture, modules));
        QualityReport quality = qualityAnalyzer.analyze(sources, architecture);
        BrainCellScore score = scoreCalculator.calculate(quality, security, dependencySecurity);
        AnalysisViews views = viewBuilder.build(architecture, files, config, modules, dependencySecurity);

        return new ProjectAnalysis(repository, detection, score, architecture, views, security, quality, warnings);
    }
}
