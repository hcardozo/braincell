package com.braincell.model.architecture;

import java.util.List;

/**
 * A Spring/JPA type of the analyzed project. {@code id} is its fully qualified name.
 *
 * @param detectedBy           why it was classified, e.g. "annotation:@Service" or "extends:JpaRepository"
 * @param implementsIds        project interfaces it implements
 * @param implementedByIds     project classes implementing it (for interfaces)
 * @param dependsOn            components injected into this one
 * @param usedBy               components this one is injected into
 * @param externalDependencies injected types that are not project components, e.g. JdbcTemplate
 */
public record Component(
        String id,
        String name,
        String packageName,
        String file,
        int line,
        ComponentKind kind,
        String detectedBy,
        boolean interfaceType,
        List<String> annotations,
        List<String> implementsIds,
        List<String> implementedByIds,
        List<InjectionRef> dependsOn,
        List<InjectionRef> usedBy,
        List<String> externalDependencies,
        List<MethodInfo> methods
) {}
