package com.braincell.model.architecture;

public record SourceParseError(
        String file,
        String message
) {}
