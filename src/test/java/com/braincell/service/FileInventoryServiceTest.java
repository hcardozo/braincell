package com.braincell.service;

import com.braincell.model.RepositoryInfo;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FileInventoryServiceTest {

    @Test
    void ordersSourceAndConfigFirstThenResourcesThenTheRest() {
        List<String> sorted = List.of(
                "(no extension)", ".DS_Store", ".bat", ".gradle", ".java", ".jpg", ".md", ".png",
                ".properties", ".webp", ".xml", ".yml").stream()
                .sorted(FileInventoryService.EXTENSION_ORDER)
                .toList();

        assertThat(sorted).containsExactly(
                ".java", ".xml", ".yml", ".properties",
                ".jpg", ".png", ".webp",
                "(no extension)", ".DS_Store", ".bat", ".gradle", ".md");
    }

    @Test
    void groupsFilesByExtension() {
        RepositoryInfo info = new FileInventoryService().inventory("https://github.com/a/b",
                List.of("README.md", "src/App.java", "pom.xml", "Dockerfile", "src/Other.java"));

        assertThat(info.totalFiles()).isEqualTo(5);
        assertThat(info.countByExtension()).containsExactly(
                java.util.Map.entry(".java", 2), java.util.Map.entry(".xml", 1),
                java.util.Map.entry("(no extension)", 1), java.util.Map.entry(".md", 1));
    }
}
