package com.braincell.service.source;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.nodes.*;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spring Boot configuration files (application*.properties / *.yml) flattened to key/value pairs
 * that keep their file, line and profile, so findings can point to the exact place.
 */
public final class ConfigIndex {

    /**
     * @param profile    from the file name (application-dev.yml) or spring.config.activate.on-profile; null for default
     * @param testResource true for files under src/test
     */
    public record ConfigProperty(
            String file,
            int line,
            String profile,
            String key,
            String value,
            boolean testResource
    ) {}

    private static final Pattern CONFIG_FILE = Pattern.compile(
            "(application|bootstrap)(-([\\w.-]+))?\\.(properties|ya?ml)");
    private static final Set<String> PROFILE_KEYS = Set.of("spring.config.activate.on-profile", "spring.profiles");

    private final List<ConfigProperty> properties = new ArrayList<>();
    private final List<String> files = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();

    private ConfigIndex() {
    }

    public static boolean isConfigFile(String path) {
        if (path.contains("/target/") || path.startsWith("target/") || path.contains("/build/")) {
            return false;
        }
        return CONFIG_FILE.matcher(path.substring(path.lastIndexOf('/') + 1)).matches();
    }

    public static ConfigIndex build(Path root, List<String> allFiles) {
        Map<String, String> contents = new LinkedHashMap<>();
        ConfigIndex index = new ConfigIndex();
        for (String file : allFiles) {
            if (isConfigFile(file)) {
                try {
                    contents.put(file, Files.readString(root.resolve(file)));
                } catch (Exception e) {
                    index.warnings.add("Could not read " + file + ": " + e.getMessage());
                }
            }
        }
        index.parseAll(contents);
        return index;
    }

    public static ConfigIndex fromContent(Map<String, String> contentsByFile) {
        ConfigIndex index = new ConfigIndex();
        index.parseAll(contentsByFile);
        return index;
    }

    private void parseAll(Map<String, String> contentsByFile) {
        contentsByFile.forEach((file, content) -> {
            files.add(file);
            Matcher matcher = CONFIG_FILE.matcher(file.substring(file.lastIndexOf('/') + 1));
            String fileProfile = matcher.matches() ? matcher.group(3) : null;
            boolean test = file.contains("src/test/");
            try {
                List<List<String[]>> documents = file.endsWith(".properties")
                        ? parseProperties(content)
                        : parseYaml(content);
                for (List<String[]> document : documents) {
                    String profile = document.stream()
                            .filter(entry -> PROFILE_KEYS.contains(entry[0]))
                            .map(entry -> entry[1])
                            .findFirst()
                            .orElse(fileProfile);
                    for (String[] entry : document) {
                        properties.add(new ConfigProperty(file, Integer.parseInt(entry[2]), profile,
                                entry[0], entry[1], test));
                    }
                }
            } catch (Exception e) {
                warnings.add("Could not parse " + file + ": " + e.getMessage());
            }
        });
    }

    public List<ConfigProperty> all() {
        return properties;
    }

    public List<String> files() {
        return files;
    }

    public List<String> warnings() {
        return warnings;
    }

    /**
     * Properties matching a key with Spring relaxed binding (case, dashes and underscores are ignored).
     */
    public List<ConfigProperty> find(String key) {
        String wanted = canonical(key);
        return properties.stream().filter(p -> canonical(p.key()).equals(wanted)).toList();
    }

    public static String canonical(String key) {
        return key.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
    }

    /**
     * Hides user:password@ credentials and password= parameters of a connection URL.
     */
    public static String maskUrlCredentials(String url) {
        if (url == null) {
            return null;
        }
        return url.replaceAll("(://[^/:@\\s]+:)[^@/\\s]+@", "$1****@")
                .replaceAll("(?i)(password=)[^&;\\s]+", "$1****");
    }

    // Each entry is {key, value, line}; "#---" splits multi-document properties files
    private List<List<String[]>> parseProperties(String content) {
        List<List<String[]>> documents = new ArrayList<>();
        List<String[]> current = new ArrayList<>();
        documents.add(current);
        String[] lines = content.split("\\R", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            int lineNumber = i + 1;
            if (line.equals("#---") || line.equals("!---")) {
                current = new ArrayList<>();
                documents.add(current);
                continue;
            }
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) {
                continue;
            }
            StringBuilder logical = new StringBuilder();
            while (line.endsWith("\\") && i + 1 < lines.length) {
                logical.append(line, 0, line.length() - 1);
                line = lines[++i].strip();
            }
            logical.append(line);
            String text = logical.toString();

            int separator = -1;
            for (int c = 0; c < text.length(); c++) {
                char ch = text.charAt(c);
                if ((ch == '=' || ch == ':' || Character.isWhitespace(ch)) && (c == 0 || text.charAt(c - 1) != '\\')) {
                    separator = c;
                    break;
                }
            }
            String key = separator < 0 ? text : text.substring(0, separator).strip();
            String value = separator < 0 ? "" : text.substring(separator + 1).strip();
            if (!value.isEmpty() && (value.charAt(0) == '=' || value.charAt(0) == ':')) {
                value = value.substring(1).strip();
            }
            current.add(new String[]{key, value, String.valueOf(lineNumber)});
        }
        return documents;
    }

    // Composes nodes instead of loading objects: safe (nothing is instantiated) and keeps line numbers
    private List<List<String[]>> parseYaml(String content) {
        List<List<String[]>> documents = new ArrayList<>();
        Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
        for (Node document : yaml.composeAll(new StringReader(content))) {
            List<String[]> entries = new ArrayList<>();
            flatten(document, "", document.getStartMark().getLine() + 1, entries);
            documents.add(entries);
        }
        return documents;
    }

    private void flatten(Node node, String prefix, int line, List<String[]> entries) {
        if (node instanceof MappingNode mapping) {
            for (NodeTuple tuple : mapping.getValue()) {
                if (!(tuple.getKeyNode() instanceof ScalarNode keyNode)) {
                    continue;
                }
                String key = prefix.isEmpty() ? keyNode.getValue() : prefix + "." + keyNode.getValue();
                flatten(tuple.getValueNode(), key, keyNode.getStartMark().getLine() + 1, entries);
            }
        } else if (node instanceof SequenceNode sequence) {
            List<Node> items = sequence.getValue();
            boolean scalars = items.stream().allMatch(item -> item instanceof ScalarNode);
            if (scalars) {
                // Spring binds scalar lists as comma-separated values too
                String joined = String.join(",", items.stream().map(item -> ((ScalarNode) item).getValue()).toList());
                entries.add(new String[]{prefix, joined, String.valueOf(line)});
            } else {
                for (int i = 0; i < items.size(); i++) {
                    flatten(items.get(i), prefix + "[" + i + "]", items.get(i).getStartMark().getLine() + 1, entries);
                }
            }
        } else if (node instanceof ScalarNode scalar && !prefix.isEmpty()) {
            entries.add(new String[]{prefix, scalar.getValue(), String.valueOf(line)});
        }
    }
}
