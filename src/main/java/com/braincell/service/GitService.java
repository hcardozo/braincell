package com.braincell.service;

import org.eclipse.jgit.api.CloneCommand;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Clones a repository into a temporary folder, hands it to the caller and always deletes it afterwards.
 */
@Service
public class GitService {

    private static final Logger log = LoggerFactory.getLogger(GitService.class);

    private final Set<String> allowedHosts;
    private final Duration cloneTimeout;
    private final long maxRepositoryBytes;

    public GitService(@Value("${braincell.git.allowed-hosts}") List<String> allowedHosts,
                      @Value("${braincell.git.clone-timeout:60s}") Duration cloneTimeout,
                      @Value("${braincell.git.max-repository-size-mb:300}") long maxRepositorySizeMb) {
        this.allowedHosts = allowedHosts.stream()
                .map(host -> host.trim().toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        this.cloneTimeout = cloneTimeout;
        this.maxRepositoryBytes = maxRepositorySizeMb * 1024 * 1024;
    }

    public <T> T withClonedRepository(String repoUrl, String accessToken, Function<Path, T> work)
            throws GitAPIException, IOException {
        validateRepoUrl(repoUrl);
        Path tempDir = Files.createTempDirectory("git-clone-");
        try {
            CloneCommand clone = Git.cloneRepository()
                    .setURI(repoUrl)
                    .setDirectory(tempDir.toFile())
                    .setDepth(1)
                    .setNoTags()
                    .setTimeout((int) cloneTimeout.toSeconds());
            if (StringUtils.hasText(accessToken)) {
                clone.setCredentialsProvider(new UsernamePasswordCredentialsProvider("token", accessToken));
            }
            try (Git git = clone.call()) {
                checkSize(tempDir);
                return work.apply(tempDir);
            }
        } finally {
            deleteDirectory(tempDir);
        }
    }

    void validateRepoUrl(String repoUrl) {
        URI uri;
        try {
            uri = new URI(repoUrl);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Invalid repository URL: " + repoUrl);
        }
        String host = uri.getHost() == null ? null : uri.getHost().toLowerCase(Locale.ROOT);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || !allowedHosts.contains(host)) {
            throw new IllegalArgumentException(
                    "Repository URL must use https and one of the allowed hosts: " + allowedHosts);
        }
    }

    // Protects the (small) server from analyzing huge repositories
    void checkSize(Path dir) throws IOException {
        long size;
        try (Stream<Path> paths = Files.walk(dir)) {
            size = paths.filter(Files::isRegularFile).mapToLong(p -> p.toFile().length()).sum();
        }
        if (size > maxRepositoryBytes) {
            throw new IllegalArgumentException("Repository is too large to analyze: " + size / (1024 * 1024)
                    + " MB (limit " + maxRepositoryBytes / (1024 * 1024) + " MB)");
        }
    }

    // JGit leaves pack files read-only, which makes plain File.delete() fail on Windows
    private void deleteDirectory(Path dir) {
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    path.toFile().setWritable(true);
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    log.warn("Could not delete {}", path, e);
                }
            });
        } catch (IOException e) {
            log.warn("Could not clean up temporary clone {}", dir, e);
        }
    }
}
