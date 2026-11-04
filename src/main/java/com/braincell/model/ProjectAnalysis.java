package com.braincell.model;

import com.braincell.model.architecture.ArchitectureModel;
import com.braincell.model.security.SecurityReport;
import com.braincell.model.view.AnalysisViews;

import java.util.List;

/**
 * Complete result of analyzing a repository. The score and the generated documentation are built on it.
 */
public record ProjectAnalysis(
        RepositoryInfo repository,
        ProjectDetection project,
        ArchitectureModel architecture,
        AnalysisViews views,
        SecurityReport security,
        List<String> warnings
) {}
