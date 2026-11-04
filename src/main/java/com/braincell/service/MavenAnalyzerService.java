package com.braincell.service;

import com.braincell.model.DependencyInfo;
import com.braincell.model.MavenModule;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Model;
import org.apache.maven.model.Parent;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.springframework.stereotype.Service;

import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Reads the pom.xml files of a cloned repository. POMs are parsed, never executed:
 * running Maven on untrusted code would let its plugins run arbitrary code.
 */
@Service
public class MavenAnalyzerService {

    private final VersionResolver versionResolver;

    public MavenAnalyzerService(VersionResolver versionResolver) {
        this.versionResolver = versionResolver;
    }

    public List<MavenModule> analyze(Path root, List<String> pomFiles) {
        Map<String, Model> modelsByPath = new LinkedHashMap<>();
        List<MavenModule> unreadable = new ArrayList<>();
        for (String pomFile : pomFiles) {
            try (Reader reader = Files.newBufferedReader(root.resolve(pomFile))) {
                modelsByPath.put(pomFile, new MavenXpp3Reader().read(reader, false));
            } catch (Exception e) {
                unreadable.add(new MavenModule(pomFile, null, null, null, null, null, null,
                        List.of(), List.of(), List.of("Could not parse pom.xml: " + e.getMessage())));
            }
        }

        Map<String, Model> localByCoordinates = new HashMap<>();
        Set<String> localArtifacts = new HashSet<>();
        modelsByPath.values().forEach(model -> {
            localByCoordinates.put(groupId(model) + ":" + model.getArtifactId() + ":" + version(model), model);
            localArtifacts.add(groupId(model) + ":" + model.getArtifactId());
        });

        List<MavenModule> modules = new ArrayList<>();
        modelsByPath.forEach((path, model) -> {
            VersionResolver.EffectivePom effective = versionResolver.resolve(model,
                    parent -> Optional.ofNullable(localByCoordinates.get(
                            parent.getGroupId() + ":" + parent.getArtifactId() + ":" + parent.getVersion())));

            List<DependencyInfo> dependencies = effective.dependencies().values().stream()
                    .map(dep -> toDependencyInfo(dep, effective, localArtifacts))
                    .toList();

            Parent parent = model.getParent();
            modules.add(new MavenModule(
                    path,
                    effective.groupId(),
                    effective.artifactId(),
                    effective.version(),
                    model.getPackaging(),
                    parent == null ? null : parent.getGroupId() + ":" + parent.getArtifactId() + ":" + parent.getVersion(),
                    effective.managedVersions().get("org.springframework.boot:spring-boot"),
                    model.getModules(),
                    dependencies,
                    effective.warnings()));
        });
        modules.addAll(unreadable);
        return modules;
    }

    private DependencyInfo toDependencyInfo(Dependency dep, VersionResolver.EffectivePom effective,
                                            Set<String> localArtifacts) {
        Map<String, String> properties = effective.properties();
        String groupId = VersionResolver.interpolate(dep.getGroupId(), properties);
        String artifactId = VersionResolver.interpolate(dep.getArtifactId(), properties);
        String key = groupId + ":" + artifactId;

        String resolvedVersion;
        String versionSource;
        if (dep.getVersion() != null) {
            resolvedVersion = VersionResolver.interpolate(dep.getVersion(), properties);
            versionSource = dep.getVersion().contains("${") ? "property" : "declared";
        } else {
            resolvedVersion = effective.managedVersions().get(key);
            versionSource = "managed";
        }
        if (resolvedVersion == null || resolvedVersion.contains("${")) {
            resolvedVersion = null;
            versionSource = "unresolved";
        }

        return new DependencyInfo(groupId, artifactId, dep.getVersion(), resolvedVersion,
                dep.getScope() == null ? "compile" : dep.getScope(), versionSource,
                localArtifacts.contains(key));
    }

    private String groupId(Model model) {
        return model.getGroupId() != null ? model.getGroupId()
                : model.getParent() != null ? model.getParent().getGroupId() : null;
    }

    private String version(Model model) {
        return model.getVersion() != null ? model.getVersion()
                : model.getParent() != null ? model.getParent().getVersion() : null;
    }
}
