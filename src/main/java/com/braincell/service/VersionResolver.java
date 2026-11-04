package com.braincell.service;

import com.braincell.client.MavenRepositoryClient;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Model;
import org.apache.maven.model.Parent;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds a simplified effective POM without running Maven: walks the parent chain
 * (local modules first, then the Maven repository), merges properties and
 * dependencyManagement, and applies imported BOMs such as spring-boot-dependencies.
 */
@Component
public class VersionResolver {

    private static final int MAX_PARENT_DEPTH = 10;
    private static final int MAX_IMPORT_DEPTH = 5;
    private static final int MAX_INTERPOLATION_PASSES = 10;
    private static final Pattern PROPERTY = Pattern.compile("\\$\\{([^}]+)}");

    private final MavenRepositoryClient repositoryClient;
    private final Map<String, EffectivePom> bomCache = new ConcurrentHashMap<>();

    public VersionResolver(MavenRepositoryClient repositoryClient) {
        this.repositoryClient = repositoryClient;
    }

    /**
     * @param dependencies inherited dependencies merged with the module's own, keyed by groupId:artifactId
     */
    public record EffectivePom(
            String groupId,
            String artifactId,
            String version,
            Map<String, String> properties,
            Map<String, String> managedVersions,
            Map<String, Dependency> dependencies,
            List<String> warnings
    ) {}

    public EffectivePom resolve(Model model, Function<Parent, Optional<Model>> localParentLookup) {
        return resolve(model, localParentLookup, 0);
    }

    public static String interpolate(String value, Map<String, String> properties) {
        if (value == null) {
            return null;
        }
        String current = value;
        for (int i = 0; i < MAX_INTERPOLATION_PASSES && current.contains("${"); i++) {
            Matcher matcher = PROPERTY.matcher(current);
            String next = matcher.replaceAll(m ->
                    Matcher.quoteReplacement(properties.getOrDefault(m.group(1), m.group(0))));
            if (next.equals(current)) {
                break;
            }
            current = next;
        }
        return current;
    }

    private EffectivePom resolve(Model model, Function<Parent, Optional<Model>> localParentLookup, int importDepth) {
        List<String> warnings = new ArrayList<>();
        // chain.get(0) is the module itself, the last element its top-most ancestor
        List<Model> chain = buildChain(model, localParentLookup, warnings);

        Parent parent = model.getParent();
        String groupId = model.getGroupId() != null ? model.getGroupId() : parent != null ? parent.getGroupId() : null;
        String version = model.getVersion() != null ? model.getVersion() : parent != null ? parent.getVersion() : null;

        Map<String, String> properties = new HashMap<>();
        for (int i = chain.size() - 1; i >= 0; i--) {
            chain.get(i).getProperties().forEach((k, v) -> properties.put(k.toString(), v.toString()));
        }
        putIfNotNull(properties, "project.groupId", groupId);
        putIfNotNull(properties, "project.artifactId", model.getArtifactId());
        putIfNotNull(properties, "project.version", version);
        putIfNotNull(properties, "pom.version", version);
        if (parent != null) {
            putIfNotNull(properties, "project.parent.groupId", parent.getGroupId());
            putIfNotNull(properties, "project.parent.artifactId", parent.getArtifactId());
            putIfNotNull(properties, "project.parent.version", parent.getVersion());
        }

        // Explicit dependencyManagement entries: the closest POM in the chain wins
        Map<String, String> managed = new HashMap<>();
        for (int i = chain.size() - 1; i >= 0; i--) {
            for (Dependency dep : managedDependencies(chain.get(i))) {
                if (!isImport(dep)) {
                    managed.put(key(dep, properties), interpolate(dep.getVersion(), properties));
                }
            }
        }

        // Imported BOMs only fill gaps; earlier imports win over later ones
        for (Model pom : chain) {
            for (Dependency dep : managedDependencies(pom)) {
                if (isImport(dep)) {
                    applyImport(dep, properties, managed, warnings, importDepth);
                }
            }
        }

        Map<String, Dependency> dependencies = new LinkedHashMap<>();
        for (int i = chain.size() - 1; i >= 0; i--) {
            for (Dependency dep : chain.get(i).getDependencies()) {
                dependencies.put(key(dep, properties), dep);
            }
        }

        return new EffectivePom(groupId, model.getArtifactId(), version,
                properties, managed, dependencies, warnings);
    }

    private List<Model> buildChain(Model model, Function<Parent, Optional<Model>> localParentLookup,
                                   List<String> warnings) {
        List<Model> chain = new ArrayList<>(List.of(model));
        Model current = model;
        while (current.getParent() != null) {
            if (chain.size() > MAX_PARENT_DEPTH) {
                warnings.add("Parent chain deeper than " + MAX_PARENT_DEPTH + " levels, stopped resolving");
                break;
            }
            Parent parent = current.getParent();
            Optional<Model> parentModel = localParentLookup.apply(parent)
                    .or(() -> repositoryClient.fetchPom(parent.getGroupId(), parent.getArtifactId(), parent.getVersion()));
            if (parentModel.isEmpty()) {
                warnings.add("Parent POM not found: " + parent.getId());
                break;
            }
            current = parentModel.get();
            chain.add(current);
        }
        return chain;
    }

    private void applyImport(Dependency dep, Map<String, String> properties, Map<String, String> managed,
                             List<String> warnings, int importDepth) {
        String groupId = interpolate(dep.getGroupId(), properties);
        String artifactId = interpolate(dep.getArtifactId(), properties);
        String version = interpolate(dep.getVersion(), properties);
        String coordinates = groupId + ":" + artifactId + ":" + version;

        if (importDepth >= MAX_IMPORT_DEPTH) {
            warnings.add("BOM import nesting too deep, skipped " + coordinates);
            return;
        }
        EffectivePom bom = bomCache.get(coordinates);
        if (bom == null) {
            Optional<Model> bomModel = repositoryClient.fetchPom(groupId, artifactId, version);
            if (bomModel.isEmpty()) {
                warnings.add("Imported BOM not found: " + coordinates);
                return;
            }
            bom = resolve(bomModel.get(), parent -> Optional.empty(), importDepth + 1);
            bomCache.put(coordinates, bom);
        }
        bom.managedVersions().forEach(managed::putIfAbsent);
    }

    private List<Dependency> managedDependencies(Model model) {
        return model.getDependencyManagement() == null
                ? List.of()
                : model.getDependencyManagement().getDependencies();
    }

    private boolean isImport(Dependency dep) {
        return "import".equals(dep.getScope()) && "pom".equals(dep.getType());
    }

    private String key(Dependency dep, Map<String, String> properties) {
        return interpolate(dep.getGroupId(), properties) + ":" + interpolate(dep.getArtifactId(), properties);
    }

    private void putIfNotNull(Map<String, String> map, String key, String value) {
        if (value != null) {
            map.put(key, value);
        }
    }
}
