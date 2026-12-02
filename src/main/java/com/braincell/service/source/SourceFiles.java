package com.braincell.service.source;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class SourceFiles {

    private SourceFiles() {
    }

    /**
     * Reads a text file as UTF-8, replacing invalid bytes instead of failing: older Java projects are
     * often encoded in ISO-8859-1 and Files.readString would reject them entirely.
     *
     * @return the content, or null when the file cannot be read
     */
    public static String read(Path path) {
        try {
            return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }
}
