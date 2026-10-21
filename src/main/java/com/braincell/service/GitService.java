package com.braincell.service;

import org.eclipse.jgit.api.CloneCommand;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class GitService {

    private final JavaAnalyzerService javaAnalyzerService;

    public GitService(JavaAnalyzerService javaAnalyzerService) {
        this.javaAnalyzerService = javaAnalyzerService;
    }

    public Map<String, Object> listFiles(String repoUrl, String accessToken) throws Exception {
        Path tempDir = Files.createTempDirectory("git-clone-");
        try {
            UsernamePasswordCredentialsProvider credentials =
                    new UsernamePasswordCredentialsProvider("token", accessToken);

            try (Git git = Git.cloneRepository()
                    .setURI(repoUrl)
                    .setDirectory(tempDir.toFile())
                    .setCredentialsProvider(credentials)
                    .call()) {
                List<String> filePaths = walkFiles(tempDir);
                Map<String, Object> result = groupByExtension(filePaths);
                analyzeJavaFiles(tempDir, filePaths, result);
                return result;
            }
        } finally {
            deleteDirectory(tempDir.toFile());
        }
    }

    private void analyzeJavaFiles(Path root, List<String> filePaths, Map<String, Object> result) {
        List<String> javaPaths = filePaths.stream()
                .filter(path -> path.endsWith(".java"))
                .toList();
        if (!javaPaths.isEmpty()) {
            result.put("javaAnalysis", javaAnalyzerService.analyzeAllJavaFiles(root, javaPaths));
        }
    }

    private List<String> walkFiles(Path root) throws IOException {
        try (Stream<Path> stream = Files.walk(root)) {
            return stream
                    .filter(Files::isRegularFile)
                    .filter(p -> !p.startsWith(root.resolve(".git")))
                    .map(root::relativize)
                    .map(Path::toString)
                    .map(s -> s.replace('\\', '/'))
                    .toList();
        }
    }

    private Map<String, Object> groupByExtension(List<String> filePaths) {
        Map<String, List<String>> byExtension = filePaths.stream()
                .collect(Collectors.groupingBy(this::getExtension, TreeMap::new, Collectors.toList()));

        Map<String, Integer> countByExtension = new LinkedHashMap<>();
        byExtension.forEach((ext, files) -> countByExtension.put(ext, files.size()));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("byExtension", byExtension);
        result.put("countByExtension", countByExtension);
        result.put("totalCount", filePaths.size());
        return result;
    }

    private String getExtension(String path) {
        int idx = path.lastIndexOf('.');
        if (idx == -1 || path.lastIndexOf('/') > idx) {
            return "(no extension)";
        }
        return path.substring(idx);
    }

    private void deleteDirectory(File dir) {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isDirectory()) {
                    deleteDirectory(f);
                } else {
                    f.delete();
                }
            }
        }
        dir.delete();
    }
}
