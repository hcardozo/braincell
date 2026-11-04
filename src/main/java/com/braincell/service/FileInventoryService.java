package com.braincell.service;

import com.braincell.model.RepositoryInfo;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class FileInventoryService {

    // Source and configuration first, then image resources, then everything else alphabetically
    private static final List<String> PRIORITY_EXTENSIONS = List.of(".java", ".xml", ".yml", ".yaml", ".properties");
    private static final Set<String> RESOURCE_EXTENSIONS = Set.of(
            ".jpg", ".jpeg", ".png", ".gif", ".webp", ".svg", ".ico", ".bmp");
    static final Comparator<String> EXTENSION_ORDER = Comparator
            .comparingInt(FileInventoryService::extensionGroup)
            .thenComparingInt(ext -> PRIORITY_EXTENSIONS.indexOf(ext.toLowerCase(Locale.ROOT)))
            .thenComparing(Comparator.naturalOrder());

    /**
     * Relative paths with forward slashes of every file in {@code root}, excluding the .git folder.
     */
    public List<String> walkFiles(Path root) {
        try (Stream<Path> stream = Files.walk(root)) {
            return stream
                    .filter(Files::isRegularFile)
                    .filter(p -> !p.startsWith(root.resolve(".git")))
                    .map(root::relativize)
                    .map(Path::toString)
                    .map(s -> s.replace('\\', '/'))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public RepositoryInfo inventory(String repoUrl, List<String> filePaths) {
        Map<String, List<String>> byExtension = filePaths.stream()
                .collect(Collectors.groupingBy(this::getExtension,
                        () -> new TreeMap<>(EXTENSION_ORDER), Collectors.toList()));

        Map<String, Integer> countByExtension = new LinkedHashMap<>();
        byExtension.forEach((ext, files) -> countByExtension.put(ext, files.size()));

        return new RepositoryInfo(repoUrl, filePaths.size(), countByExtension, byExtension);
    }

    private static int extensionGroup(String extension) {
        String ext = extension.toLowerCase(Locale.ROOT);
        if (PRIORITY_EXTENSIONS.contains(ext)) {
            return 0;
        }
        return RESOURCE_EXTENSIONS.contains(ext) ? 1 : 2;
    }

    private String getExtension(String path) {
        int idx = path.lastIndexOf('.');
        if (idx == -1 || path.lastIndexOf('/') > idx) {
            return "(no extension)";
        }
        return path.substring(idx);
    }
}
