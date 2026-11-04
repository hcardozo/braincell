package com.braincell.service.source;

import com.braincell.model.architecture.SourceParseError;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Parses every Java file of a project once and indexes its types, so that analyzers share the same ASTs.
 * Type resolution is name based (imports, same package, nested types); it does not need the project's
 * dependencies on the classpath, which keeps it fast and robust for the Spring beans we care about.
 */
public final class JavaSourceIndex {

    public record SourceType(
            String fqn,
            String simpleName,
            String packageName,
            String file,
            TypeDeclaration<?> declaration,
            CompilationUnit unit
    ) {}

    private final Map<String, CompilationUnit> unitsByFile = new LinkedHashMap<>();
    private final Map<String, SourceType> typesByFqn = new LinkedHashMap<>();
    private final Map<String, List<SourceType>> typesBySimpleName = new HashMap<>();
    private final List<SourceParseError> errors = new ArrayList<>();

    private JavaSourceIndex() {
    }

    public static JavaSourceIndex build(Path root, List<String> javaFiles) {
        Map<String, String> sources = new LinkedHashMap<>();
        JavaSourceIndex index = new JavaSourceIndex();
        for (String file : javaFiles) {
            try {
                sources.put(file, Files.readString(root.resolve(file)));
            } catch (Exception e) {
                index.errors.add(new SourceParseError(file, "Could not read file: " + e.getMessage()));
            }
        }
        index.parseAll(sources);
        return index;
    }

    public static JavaSourceIndex fromSources(Map<String, String> sourcesByFile) {
        JavaSourceIndex index = new JavaSourceIndex();
        index.parseAll(sourcesByFile);
        return index;
    }

    private void parseAll(Map<String, String> sourcesByFile) {
        JavaParser parser = new JavaParser(new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21));
        sourcesByFile.forEach((file, source) -> {
            ParseResult<CompilationUnit> result = parser.parse(source);
            if (result.getResult().isEmpty() || !result.isSuccessful()) {
                String message = result.getProblems().isEmpty()
                        ? "Unknown parse error"
                        : result.getProblems().getFirst().getVerboseMessage();
                errors.add(new SourceParseError(file, message));
                if (result.getResult().isEmpty()) {
                    return;
                }
            }
            CompilationUnit unit = result.getResult().get();
            unitsByFile.put(file, unit);
            String packageName = unit.getPackageDeclaration().map(p -> p.getNameAsString()).orElse("");
            for (TypeDeclaration<?> type : unit.findAll(TypeDeclaration.class)) {
                String fqn = type.getFullyQualifiedName().orElse(type.getNameAsString());
                SourceType sourceType = new SourceType(fqn, type.getNameAsString(), packageName, file, type, unit);
                typesByFqn.putIfAbsent(fqn, sourceType);
                typesBySimpleName.computeIfAbsent(sourceType.simpleName(), k -> new ArrayList<>()).add(sourceType);
            }
        });
    }

    public Collection<SourceType> types() {
        return typesByFqn.values();
    }

    public Optional<SourceType> type(String fqn) {
        return Optional.ofNullable(typesByFqn.get(fqn));
    }

    public Map<String, CompilationUnit> units() {
        return unitsByFile;
    }

    public List<SourceParseError> errors() {
        return errors;
    }

    public int fileCount() {
        return unitsByFile.size() + (int) errors.stream().filter(e -> !unitsByFile.containsKey(e.file())).count();
    }

    /**
     * Resolves a type name (simple, or qualified without generics) as seen from {@code context}
     * to a project type. Types from libraries resolve to empty.
     */
    public Optional<SourceType> resolve(String typeName, SourceType context) {
        if (typeName == null || typeName.isEmpty()) {
            return Optional.empty();
        }
        String name = eraseGenerics(typeName);
        if (typesByFqn.containsKey(name)) {
            return Optional.of(typesByFqn.get(name));
        }

        String first = name.contains(".") ? name.substring(0, name.indexOf('.')) : name;
        String rest = name.contains(".") ? name.substring(name.indexOf('.')) : "";

        // nested types of the context and its enclosing types
        String enclosing = context.fqn();
        while (!enclosing.isEmpty()) {
            SourceType nested = typesByFqn.get(enclosing + "." + name);
            if (nested != null) {
                return Optional.of(nested);
            }
            int dot = enclosing.lastIndexOf('.');
            enclosing = dot < 0 ? "" : enclosing.substring(0, dot);
            if (enclosing.equals(context.packageName())) {
                break;
            }
        }

        for (ImportDeclaration imp : context.unit().getImports()) {
            if (imp.isStatic()) {
                continue;
            }
            String imported = imp.getNameAsString();
            if (!imp.isAsterisk() && (imported.endsWith("." + first) || imported.equals(first))) {
                return Optional.ofNullable(typesByFqn.get(imported + rest));
            }
        }

        String samePackage = context.packageName().isEmpty() ? name : context.packageName() + "." + name;
        if (typesByFqn.containsKey(samePackage)) {
            return Optional.of(typesByFqn.get(samePackage));
        }

        for (ImportDeclaration imp : context.unit().getImports()) {
            if (imp.isAsterisk() && !imp.isStatic()) {
                SourceType wildcard = typesByFqn.get(imp.getNameAsString() + "." + name);
                if (wildcard != null) {
                    return Optional.of(wildcard);
                }
            }
        }

        // last resort: a unique simple name anywhere in the project
        if (!name.contains(".")) {
            List<SourceType> candidates = typesBySimpleName.getOrDefault(name, List.of());
            if (candidates.size() == 1) {
                return Optional.of(candidates.getFirst());
            }
        }
        return Optional.empty();
    }

    public static String eraseGenerics(String typeName) {
        int generic = typeName.indexOf('<');
        String erased = generic < 0 ? typeName : typeName.substring(0, generic);
        return erased.replace("[]", "").replace("...", "").trim();
    }
}
