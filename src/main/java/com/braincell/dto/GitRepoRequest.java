package com.braincell.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * @param accessToken optional; only needed for private repositories
 */
public record GitRepoRequest(
        @NotBlank String repoUrl,
        String accessToken
) {}
