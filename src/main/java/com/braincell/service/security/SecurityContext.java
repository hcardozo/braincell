package com.braincell.service.security;

import com.braincell.model.DependencyInfo;
import com.braincell.model.MavenModule;
import com.braincell.model.architecture.ArchitectureModel;
import com.braincell.model.architecture.Component;
import com.braincell.service.source.ConfigIndex;
import com.braincell.service.source.JavaSourceIndex;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.TypeDeclaration;

import java.util.List;
import java.util.function.Predicate;

public record SecurityContext(
        JavaSourceIndex sources,
        ConfigIndex config,
        ArchitectureModel architecture,
        List<MavenModule> modules
) {

    /**
     * Id of the project component that contains {@code node}, or null.
     */
    public String componentIdAt(Node node) {
        return node.findAncestor(TypeDeclaration.class)
                .flatMap(type -> ((TypeDeclaration<?>) type).getFullyQualifiedName())
                .filter(fqn -> architecture.components().stream().map(Component::id).anyMatch(fqn::equals))
                .orElse(null);
    }

    public boolean hasDependency(Predicate<DependencyInfo> predicate) {
        return modules.stream().flatMap(m -> m.dependencies().stream()).anyMatch(predicate);
    }

    public static int line(Node node) {
        return node.getBegin().map(p -> p.line).orElse(0);
    }
}
