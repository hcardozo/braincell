package com.braincell.dto;

import jakarta.validation.constraints.NotBlank;

public record GitRepoRequest(
        @NotBlank String repoUrl,
        @NotBlank String accessToken
) {}
