package com.braincell.service.architecture;

import com.braincell.model.architecture.Endpoint;
import com.braincell.model.architecture.EndpointParameter;
import com.braincell.service.source.JavaSourceIndex;
import com.braincell.service.source.JavaSourceIndex.SourceType;
import com.braincell.service.source.OpenApiSpecs;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.ast.nodeTypes.NodeWithAnnotations;
import com.github.javaparser.ast.type.ClassOrInterfaceType;

import java.util.*;

/**
 * Extracts the HTTP endpoints of a Spring MVC controller. Mappings are read from the controller,
 * from project interfaces it implements, or from an OpenAPI spec when it implements generated interfaces.
 */
final class EndpointExtractor {

    private static final Map<String, String> VERB_BY_MAPPING = Map.of(
            "GetMapping", "GET",
            "PostMapping", "POST",
            "PutMapping", "PUT",
            "DeleteMapping", "DELETE",
            "PatchMapping", "PATCH");

    private static final Map<String, String> SOURCE_BY_ANNOTATION = Map.of(
            "PathVariable", "PATH",
            "RequestParam", "QUERY",
            "RequestBody", "BODY",
            "RequestHeader", "HEADER",
            "ModelAttribute", "MODEL");

    private static final Set<String> SECURITY_ANNOTATIONS = Set.of(
            "PreAuthorize", "PostAuthorize", "Secured", "RolesAllowed", "PermitAll", "DenyAll");

    private EndpointExtractor() {
    }

    static List<Endpoint> extract(SourceType controller, JavaSourceIndex index, OpenApiSpecs specs, List<String> warnings) {
        TypeDeclaration<?> type = controller.declaration();
        List<SourceType> projectInterfaces = new ArrayList<>();
        List<String> externalInterfaces = new ArrayList<>();
        if (type instanceof ClassOrInterfaceDeclaration declaration) {
            for (ClassOrInterfaceType implemented : declaration.getImplementedTypes()) {
                index.resolve(implemented.getNameWithScope(), controller)
                        .ifPresentOrElse(projectInterfaces::add, () -> externalInterfaces.add(implemented.getNameAsString()));
            }
        }

        List<String> prefixes = Annotations.find(type, "RequestMapping")
                .or(() -> projectInterfaces.stream()
                        .map(i -> Annotations.find(i.declaration(), "RequestMapping"))
                        .flatMap(Optional::stream)
                        .findFirst())
                .map(mapping -> paths(mapping, type))
                .orElse(List.of(""));
        List<String> classSecurity = securityAnnotations(type, type);

        List<Endpoint> endpoints = new ArrayList<>();
        List<MethodDeclaration> unmapped = new ArrayList<>();
        for (MethodDeclaration method : type.getMethods()) {
            Optional<AnnotationExpr> mapping = mapping(method);
            MethodDeclaration declaringMethod = method;
            String source = "ANNOTATION";
            if (mapping.isEmpty()) {
                Optional<MethodDeclaration> inherited = projectInterfaces.stream()
                        .flatMap(i -> i.declaration().getMethods().stream())
                        .filter(m -> m.getNameAsString().equals(method.getNameAsString())
                                && m.getParameters().size() == method.getParameters().size())
                        .filter(m -> mapping(m).isPresent())
                        .findFirst();
                if (inherited.isEmpty()) {
                    if (Annotations.has(method, "Override")) {
                        unmapped.add(method);
                    }
                    continue;
                }
                declaringMethod = inherited.get();
                mapping = mapping(declaringMethod);
                source = "INTERFACE";
            }

            List<String> security = new ArrayList<>(classSecurity);
            security.addAll(securityAnnotations(method, type));
            if (declaringMethod != method) {
                security.addAll(securityAnnotations(declaringMethod, type));
            }
            for (String prefix : prefixes) {
                for (String path : paths(mapping.get(), type)) {
                    for (String verb : verbs(mapping.get())) {
                        endpoints.add(endpoint(controller, method, verb, join(prefix, path), source,
                                parameters(declaringMethod, type), security));
                    }
                }
            }
        }

        if (!unmapped.isEmpty() && !externalInterfaces.isEmpty()) {
            List<Endpoint> fromSpec = fromOpenApi(controller, unmapped, externalInterfaces, prefixes, classSecurity, specs);
            endpoints.addAll(fromSpec);
            if (fromSpec.isEmpty()) {
                warnings.add(controller.simpleName() + " implements " + String.join(", ", externalInterfaces)
                        + ", not present in the repository (probably generated, e.g. by OpenAPI Generator):"
                        + " its endpoints could not be detected");
            }
        }
        return endpoints;
    }

    private static List<Endpoint> fromOpenApi(SourceType controller, List<MethodDeclaration> methods,
                                              List<String> externalInterfaces, List<String> prefixes,
                                              List<String> classSecurity, OpenApiSpecs specs) {
        List<Endpoint> endpoints = new ArrayList<>();
        for (MethodDeclaration method : methods) {
            List<OpenApiSpecs.Operation> candidates = specs.operations().stream()
                    .filter(op -> method.getNameAsString().equals(op.operationId()))
                    .toList();
            // OpenAPI Generator names the interface after the tag; prefer operations of our interface
            List<OpenApiSpecs.Operation> byTag = candidates.stream()
                    .filter(op -> op.tag() != null && externalInterfaces.contains(interfaceName(op.tag())))
                    .toList();
            List<OpenApiSpecs.Operation> matches = byTag.isEmpty() ? candidates : byTag;
            if (matches.size() > 1 && byTag.isEmpty()) {
                continue;
            }
            List<String> security = new ArrayList<>(classSecurity);
            security.addAll(securityAnnotations(method, controller.declaration()));
            for (OpenApiSpecs.Operation operation : matches) {
                for (String prefix : prefixes) {
                    endpoints.add(endpoint(controller, method, operation.httpMethod(), join(prefix, operation.path()),
                            "OPENAPI", operation.parameters(), security));
                }
            }
        }
        return endpoints;
    }

    static String interfaceName(String tag) {
        StringBuilder name = new StringBuilder();
        for (String part : tag.split("[^A-Za-z0-9]+")) {
            if (!part.isEmpty()) {
                name.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
            }
        }
        return name + "Api";
    }

    private static Endpoint endpoint(SourceType controller, MethodDeclaration method, String verb, String path,
                                     String source, List<EndpointParameter> parameters, List<String> security) {
        return new Endpoint(verb + " " + path, verb, path, controller.fqn(), MethodIds.of(controller.fqn(), method),
                method.getBegin().map(p -> p.line).orElse(0), source, parameters, method.getType().asString(),
                List.copyOf(new LinkedHashSet<>(security)));
    }

    private static Optional<AnnotationExpr> mapping(MethodDeclaration method) {
        return method.getAnnotations().stream()
                .filter(a -> VERB_BY_MAPPING.containsKey(Annotations.simpleName(a))
                        || Annotations.simpleName(a).equals("RequestMapping"))
                .findFirst();
    }

    static String join(String prefix, String path) {
        String joined = ("/" + prefix + "/" + path).replaceAll("/+", "/");
        return joined.length() > 1 && joined.endsWith("/") ? joined.substring(0, joined.length() - 1) : joined;
    }

    private static List<String> paths(AnnotationExpr mapping, TypeDeclaration<?> owner) {
        List<String> paths = Annotations.attribute(mapping, "value", "path")
                .map(e -> Annotations.strings(e, owner))
                .orElse(List.of());
        return paths.isEmpty() ? List.of("") : paths;
    }

    private static List<String> verbs(AnnotationExpr mapping) {
        String verb = VERB_BY_MAPPING.get(Annotations.simpleName(mapping));
        if (verb != null) {
            return List.of(verb);
        }
        Optional<Expression> method = Annotations.attribute(mapping, "method");
        if (method.isEmpty()) {
            return List.of("ANY");
        }
        List<Expression> values = method.get() instanceof ArrayInitializerExpr array
                ? array.getValues()
                : List.of(method.get());
        List<String> verbs = values.stream()
                .map(v -> v instanceof FieldAccessExpr f ? f.getNameAsString() : v.toString())
                .toList();
        return verbs.isEmpty() ? List.of("ANY") : verbs;
    }

    private static List<EndpointParameter> parameters(MethodDeclaration method, TypeDeclaration<?> owner) {
        List<EndpointParameter> parameters = new ArrayList<>();
        for (Parameter parameter : method.getParameters()) {
            for (AnnotationExpr annotation : parameter.getAnnotations()) {
                String source = SOURCE_BY_ANNOTATION.get(Annotations.simpleName(annotation));
                if (source != null) {
                    String name = Annotations.attribute(annotation, "value", "name")
                            .map(e -> Annotations.strings(e, owner))
                            .filter(values -> !values.isEmpty() && !values.getFirst().isEmpty())
                            .map(List::getFirst)
                            .orElse(parameter.getNameAsString());
                    parameters.add(new EndpointParameter(name, parameter.getType().asString(), source));
                    break;
                }
            }
        }
        return parameters;
    }

    private static List<String> securityAnnotations(NodeWithAnnotations<?> node, TypeDeclaration<?> owner) {
        return node.getAnnotations().stream()
                .filter(a -> SECURITY_ANNOTATIONS.contains(Annotations.simpleName(a)))
                .map(a -> {
                    List<String> values = Annotations.attribute(a, "value")
                            .map(e -> Annotations.strings(e, owner))
                            .orElse(List.of());
                    return "@" + Annotations.simpleName(a) + (values.isEmpty() ? "" : "(" + String.join(", ", values) + ")");
                })
                .toList();
    }
}
