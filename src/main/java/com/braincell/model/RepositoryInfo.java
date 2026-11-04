package com.braincell.model;

import java.util.List;
import java.util.Map;

/**
 * File inventory of the analyzed Git repository.
 */
public record RepositoryInfo(
        String url,
        int totalFiles,
        Map<String, Integer> countByExtension,
        Map<String, List<String>> byExtension
) {}
