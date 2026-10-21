package com.braincell.controller;

import com.braincell.dto.GitRepoRequest;
import com.braincell.service.GitService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/git")
public class GitController {

    private final GitService gitService;

    public GitController(GitService gitService) {
        this.gitService = gitService;
    }

    @PostMapping("/analyze")
    public ResponseEntity<?> analyzeRepo(@Valid @RequestBody GitRepoRequest request) {
        try {
            Map<String, Object> files = gitService.listFiles(request.repoUrl(), request.accessToken());
            return ResponseEntity.ok(Map.of(
                    "repoUrl", request.repoUrl(),
                    "files", files
            ));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }
}
