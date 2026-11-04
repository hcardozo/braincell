package com.braincell.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GitServiceTest {

    private final GitService gitService = new GitService(List.of("github.com", " GitLab.com "), Duration.ofSeconds(60), 1);

    @Test
    void acceptsHttpsUrlsOnAllowedHosts() {
        assertThatCode(() -> gitService.validateRepoUrl("https://github.com/spring-projects/spring-petclinic.git"))
                .doesNotThrowAnyException();
        assertThatCode(() -> gitService.validateRepoUrl("https://gitlab.com/group/project"))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsOtherSchemesAndHosts() {
        for (String url : List.of("file:///etc", "http://github.com/a/b", "https://169.254.169.254/latest",
                "https://github.com.evil.io/a/b", "not a url")) {
            assertThatThrownBy(() -> gitService.validateRepoUrl(url))
                    .as(url)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsRepositoriesAboveTheSizeLimit(@TempDir Path dir) throws Exception {
        Files.write(dir.resolve("small.txt"), new byte[1024]);
        assertThatCode(() -> gitService.checkSize(dir)).doesNotThrowAnyException();

        Files.write(dir.resolve("big.bin"), new byte[2 * 1024 * 1024]);
        assertThatThrownBy(() -> gitService.checkSize(dir))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit 1 MB");
    }
}
