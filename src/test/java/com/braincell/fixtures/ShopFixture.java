package com.braincell.fixtures;

import com.braincell.model.DependencyInfo;
import com.braincell.model.MavenModule;
import com.braincell.model.architecture.ArchitectureModel;
import com.braincell.model.architecture.Component;
import com.braincell.model.architecture.MethodInfo;
import com.braincell.service.FileInventoryService;
import com.braincell.service.architecture.ArchitectureAnalyzer;
import com.braincell.service.security.SecurityAnalyzerService;
import com.braincell.service.security.SecurityContext;
import com.braincell.service.security.rules.*;
import com.braincell.service.source.ConfigIndex;
import com.braincell.service.source.JavaSourceIndex;

import java.nio.file.Path;
import java.util.List;

/**
 * The "shop" sample project under src/test/resources/fixtures/shop, analyzed once per test class.
 */
public final class ShopFixture {

    public final Path root;
    public final List<String> files;
    public final JavaSourceIndex sources;
    public final ConfigIndex config;
    public final ArchitectureModel architecture;
    public final List<MavenModule> modules;

    public ShopFixture() {
        try {
            root = Path.of(ShopFixture.class.getResource("/fixtures/shop").toURI());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        files = new FileInventoryService().walkFiles(root);
        sources = JavaSourceIndex.build(root, files.stream()
                .filter(f -> f.endsWith(".java") && !f.contains("src/test/"))
                .toList());
        config = ConfigIndex.build(root, files);
        architecture = new ArchitectureAnalyzer().analyze(sources);
        modules = List.of(new MavenModule("pom.xml", "com.shop", "shop", "1.0", "jar", null, "3.5.0", List.of(),
                List.of(dependency("org.springframework.boot", "spring-boot-starter-web", "3.5.0"),
                        dependency("org.springframework.boot", "spring-boot-starter-actuator", "3.5.0"),
                        dependency("org.springframework.boot", "spring-boot-starter-security", "3.5.0"),
                        dependency("org.postgresql", "postgresql", "42.7.11")),
                List.of()));
    }

    public static SecurityAnalyzerService securityAnalyzer() {
        return new SecurityAnalyzerService(List.of(new HardcodedSecretRule(), new SqlConcatenationRule(),
                new CsrfDisabledRule(), new CorsWildcardRule(), new ActuatorExposureRule(),
                new MissingSpringSecurityRule(), new H2ConsoleRule(), new DebugConfigurationRule()));
    }

    public SecurityContext securityContext() {
        return new SecurityContext(sources, config, architecture, modules);
    }

    public Component component(String simpleName) {
        return architecture.components().stream()
                .filter(c -> c.name().equals(simpleName))
                .findFirst()
                .orElseThrow(() -> new AssertionError("component not found: " + simpleName));
    }

    public MethodInfo method(String componentName, String signature) {
        return component(componentName).methods().stream()
                .filter(m -> m.signature().equals(signature))
                .findFirst()
                .orElseThrow(() -> new AssertionError("method not found: " + componentName + "#" + signature));
    }

    private static DependencyInfo dependency(String groupId, String artifactId, String version) {
        return new DependencyInfo(groupId, artifactId, null, version, "compile", "managed", false);
    }
}
