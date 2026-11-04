package com.braincell.controller;

import com.braincell.dto.GitRepoRequest;
import com.braincell.service.AnalysisBusyException;
import com.braincell.service.ProjectAnalysisService;
import jakarta.validation.Valid;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/git")
public class GitController {

    private static final Logger log = LoggerFactory.getLogger(GitController.class);

    private final ProjectAnalysisService projectAnalysisService;

    public GitController(ProjectAnalysisService projectAnalysisService) {
        this.projectAnalysisService = projectAnalysisService;
    }

    @PostMapping("/analyze")
    public ResponseEntity<?> analyzeRepo(@Valid @RequestBody GitRepoRequest request) {
        try {
            return ResponseEntity.ok(projectAnalysisService.analyzeRepository(request.repoUrl(), request.accessToken()));
        } catch (IllegalArgumentException | GitAPIException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (AnalysisBusyException e) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("Analysis of {} failed", request.repoUrl(), e);
            return ResponseEntity.internalServerError().body(Map.of("error", "Analysis failed: " + e.getMessage()));
        }
    }
}
