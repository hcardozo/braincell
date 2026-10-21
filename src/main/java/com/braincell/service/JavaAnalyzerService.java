package com.braincell.service;

import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.*;

@Service
public class JavaAnalyzerService {

    private static final Map<String, String> LAYER_BY_ANNOTATION = new LinkedHashMap<>();

    static {
        LAYER_BY_ANNOTATION.put("RestController", "controller");
        LAYER_BY_ANNOTATION.put("Controller", "controller");
        LAYER_BY_ANNOTATION.put("Service", "service");
        LAYER_BY_ANNOTATION.put("Repository", "repository");
        LAYER_BY_ANNOTATION.put("Entity", "entity");
        LAYER_BY_ANNOTATION.put("Table", "entity");
        LAYER_BY_ANNOTATION.put("Document", "entity");
        LAYER_BY_ANNOTATION.put("Configuration", "configuration");
        LAYER_BY_ANNOTATION.put("SpringBootApplication", "configuration");
        LAYER_BY_ANNOTATION.put("Component", "component");
    }

    public Map<String, Object> analyzeAllJavaFiles(Path root, List<String> javaPaths) {
        List<Map<String, Object>> files = new ArrayList<>();
        Map<String, Integer> layerCount = new LinkedHashMap<>();
        List<Map<String, Object>> entities = new ArrayList<>();

        for (String relPath : javaPaths) {
            Path fullPath = root.resolve(relPath);
            Map<String, Object> analysis = analyzeSingleFile(fullPath, relPath);
            files.add(analysis);

            String layer = (String) analysis.get("layer");
            layerCount.merge(layer, 1, Integer::sum);

            if ("entity".equals(layer)) {
                entities.add(Map.of(
                        "file", relPath,
                        "className", analysis.get("className"),
                        "annotations", analysis.get("annotations")
                ));
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("totalJavaFiles", javaPaths.size());
        result.put("layerDistribution", layerCount);
        if (!entities.isEmpty()) {
            result.put("entitiesFound", entities);
        }
        result.put("files", files);
        return result;
    }

    private Map<String, Object> analyzeSingleFile(Path fullPath, String relPath) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("file", relPath);
        try {
            CompilationUnit cu = StaticJavaParser.parse(fullPath.toFile());

            result.put("package", cu.getPackageDeclaration()
                    .map(pd -> pd.getName().asString()).orElse("(default)"));

            String className = cu.getPrimaryTypeName().orElse("(unknown)");
            result.put("className", className);

            List<String> typeAnnotations = cu.getPrimaryType()
                    .map(TypeDeclaration::getAnnotations)
                    .orElse(new com.github.javaparser.ast.NodeList<>())
                    .stream()
                    .map(AnnotationExpr::getNameAsString)
                    .toList();
            result.put("annotations", typeAnnotations);

            String layer = detectLayer(typeAnnotations);
            result.put("layer", layer);

            boolean hasRequestMapping = cu.findAll(AnnotationExpr.class).stream()
                    .anyMatch(a -> a.getNameAsString().matches(
                            "RequestMapping|GetMapping|PostMapping|PutMapping|DeleteMapping|PatchMapping"));
            result.put("hasRequestMapping", hasRequestMapping);

            result.put("hasErrors", false);
        } catch (Exception e) {
            result.put("hasErrors", true);
            result.put("error", e.getMessage());
            result.put("layer", "unknown");
        }
        return result;
    }

    private String detectLayer(List<String> annotations) {
        for (var entry : LAYER_BY_ANNOTATION.entrySet()) {
            if (annotations.contains(entry.getKey())) {
                return entry.getValue();
            }
        }
        return "other";
    }
}
