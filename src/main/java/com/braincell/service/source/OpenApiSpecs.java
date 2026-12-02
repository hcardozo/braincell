package com.braincell.service.source;

import com.braincell.model.architecture.EndpointParameter;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Operations declared in OpenAPI/Swagger specs of the repository. API-first projects generate their
 * controller interfaces at build time, so the spec is the only place where their endpoints are visible.
 */
public final class OpenApiSpecs {

    /**
     * @param tag first tag; OpenAPI Generator names the generated interface after it (tag "owners" -> OwnersApi)
     */
    public record Operation(
            String file,
            String path,
            String httpMethod,
            String operationId,
            String tag,
            List<EndpointParameter> parameters
    ) {}

    private static final Pattern SPEC_MARKER = Pattern.compile("(?m)^\\s*[\"']?(openapi|swagger)[\"']?\\s*:");
    private static final Set<String> VERBS = Set.of("get", "post", "put", "delete", "patch", "head", "options");
    private static final long MAX_SPEC_SIZE = 5 * 1024 * 1024;

    private final List<Operation> operations = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();

    private OpenApiSpecs() {
    }

    public static OpenApiSpecs empty() {
        return new OpenApiSpecs();
    }

    public static OpenApiSpecs build(Path root, List<String> files) {
        Map<String, String> contents = new LinkedHashMap<>();
        OpenApiSpecs specs = new OpenApiSpecs();
        for (String file : files) {
            if (!isCandidate(file)) {
                continue;
            }
            try {
                Path path = root.resolve(file);
                if (Files.size(path) <= MAX_SPEC_SIZE) {
                    String content = SourceFiles.read(path);
                    if (content != null) {
                        contents.put(file, content);
                    }
                }
            } catch (Exception e) {
                specs.warnings.add("Could not read " + file + ": " + e.getMessage());
            }
        }
        specs.parseAll(contents);
        return specs;
    }

    public static OpenApiSpecs fromContent(Map<String, String> contentsByFile) {
        OpenApiSpecs specs = new OpenApiSpecs();
        specs.parseAll(contentsByFile);
        return specs;
    }

    public List<Operation> operations() {
        return operations;
    }

    public List<String> warnings() {
        return warnings;
    }

    private static boolean isCandidate(String file) {
        boolean ignored = file.startsWith("target/") || file.contains("/target/") || file.contains("node_modules/")
                || file.contains("src/test/");
        return !ignored && (file.endsWith(".yml") || file.endsWith(".yaml") || file.endsWith(".json"));
    }

    private void parseAll(Map<String, String> contentsByFile) {
        contentsByFile.forEach((file, content) -> {
            if (!SPEC_MARKER.matcher(content).find()) {
                return;
            }
            try {
                Object document = new Yaml(new SafeConstructor(new LoaderOptions())).load(content);
                if (document instanceof Map<?, ?> spec && spec.get("paths") instanceof Map<?, ?> paths) {
                    paths.forEach((path, item) -> parsePath(file, String.valueOf(path), item, spec));
                }
            } catch (Exception e) {
                warnings.add("Could not parse OpenAPI spec " + file + ": " + e.getMessage());
            }
        });
    }

    private void parsePath(String file, String path, Object item, Map<?, ?> spec) {
        if (!(item instanceof Map<?, ?> pathItem)) {
            return;
        }
        List<EndpointParameter> shared = parameters(pathItem.get("parameters"), spec);
        pathItem.forEach((verb, value) -> {
            String httpMethod = String.valueOf(verb).toLowerCase(Locale.ROOT);
            if (!VERBS.contains(httpMethod) || !(value instanceof Map<?, ?> operation)) {
                return;
            }
            List<EndpointParameter> parameters = new ArrayList<>(shared);
            parameters.addAll(parameters(operation.get("parameters"), spec));
            if (operation.get("requestBody") instanceof Map<?, ?> body) {
                parameters.add(new EndpointParameter("body", bodyType(resolveRef(body, spec)), "BODY"));
            }
            String tag = operation.get("tags") instanceof List<?> tags && !tags.isEmpty() ? String.valueOf(tags.getFirst()) : null;
            Object operationId = operation.get("operationId");
            operations.add(new Operation(file, path, httpMethod.toUpperCase(Locale.ROOT),
                    operationId == null ? null : String.valueOf(operationId), tag, parameters));
        });
    }

    private List<EndpointParameter> parameters(Object value, Map<?, ?> spec) {
        List<EndpointParameter> parameters = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (resolveRef(item, spec) instanceof Map<?, ?> parameter) {
                    String in = String.valueOf(parameter.get("in")).toUpperCase(Locale.ROOT);
                    String source = switch (in) {
                        case "PATH" -> "PATH";
                        case "QUERY" -> "QUERY";
                        case "HEADER" -> "HEADER";
                        default -> in;
                    };
                    parameters.add(new EndpointParameter(String.valueOf(parameter.get("name")),
                            schemaType(parameter.get("schema"), parameter.get("type")), source));
                }
            }
        }
        return parameters;
    }

    private String bodyType(Object body) {
        if (body instanceof Map<?, ?> map && map.get("content") instanceof Map<?, ?> content && !content.isEmpty()
                && content.values().iterator().next() instanceof Map<?, ?> media) {
            return schemaType(media.get("schema"), null);
        }
        return null;
    }

    private String schemaType(Object schema, Object fallbackType) {
        if (schema instanceof Map<?, ?> map) {
            if (map.get("$ref") instanceof String ref) {
                return ref.substring(ref.lastIndexOf('/') + 1);
            }
            if ("array".equals(map.get("type"))) {
                return "List<" + schemaType(map.get("items"), null) + ">";
            }
            return map.get("type") == null ? null : String.valueOf(map.get("type"));
        }
        return fallbackType == null ? null : String.valueOf(fallbackType);
    }

    // Resolves local references such as "#/components/parameters/ownerId"
    private Object resolveRef(Object value, Map<?, ?> spec) {
        if (value instanceof Map<?, ?> map && map.get("$ref") instanceof String ref && ref.startsWith("#/")) {
            Object current = spec;
            for (String segment : ref.substring(2).split("/")) {
                current = current instanceof Map<?, ?> node ? node.get(segment) : null;
            }
            return current == null ? value : current;
        }
        return value;
    }
}
