package com.braincell.service.architecture;

import com.braincell.model.architecture.*;
import com.braincell.service.source.JavaSourceIndex;
import com.braincell.service.source.JavaSourceIndex.SourceType;
import com.braincell.service.source.OpenApiSpecs;
import com.github.javaparser.ast.body.*;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

import static com.braincell.model.architecture.ComponentKind.*;

/**
 * Builds the architecture model: which Spring components exist, who injects whom,
 * which method calls which (and is called by which), endpoints, entities and repositories.
 */
@Service
public class ArchitectureAnalyzer {

    private static final int MAX_HIERARCHY_DEPTH = 5;

    // Checked in order: the first annotation found decides the kind
    private static final List<Map.Entry<String, ComponentKind>> KIND_BY_ANNOTATION = List.of(
            Map.entry("SpringBootApplication", APPLICATION),
            Map.entry("RestControllerAdvice", CONTROLLER_ADVICE),
            Map.entry("ControllerAdvice", CONTROLLER_ADVICE),
            Map.entry("RestController", CONTROLLER),
            Map.entry("Controller", CONTROLLER),
            Map.entry("Service", SERVICE),
            Map.entry("Repository", REPOSITORY),
            Map.entry("RepositoryRestResource", REPOSITORY),
            Map.entry("Entity", ENTITY),
            Map.entry("Document", ENTITY),
            Map.entry("MappedSuperclass", MAPPED_SUPERCLASS),
            Map.entry("Embeddable", EMBEDDABLE),
            Map.entry("EnableWebSecurity", SECURITY_CONFIGURATION),
            Map.entry("EnableMethodSecurity", SECURITY_CONFIGURATION),
            Map.entry("Configuration", CONFIGURATION),
            Map.entry("ConfigurationProperties", CONFIGURATION_PROPERTIES),
            Map.entry("FeignClient", HTTP_CLIENT),
            Map.entry("Component", COMPONENT));

    private static final Set<String> INJECTION_ANNOTATIONS = Set.of("Autowired", "Inject", "Resource");

    private static final Set<ComponentKind> ENTITY_KINDS = EnumSet.of(ENTITY, MAPPED_SUPERCLASS, EMBEDDABLE);

    // Injected values that are configuration, not beans
    private static final Set<String> NON_BEAN_TYPES = Set.of(
            "String", "Integer", "Long", "Boolean", "Double", "Float", "Short", "Byte", "Character",
            "int", "long", "boolean", "double", "float", "short", "byte", "char", "Object",
            "List", "Set", "Map", "Collection", "Optional", "Duration", "BigDecimal");

    private record Classification(ComponentKind kind, String detectedBy) {}

    private record InjectionPoint(String typeName, String via, String name) {}

    private static final class MethodBuilder {
        final String id;
        final String name;
        final String signature;
        final int line;
        final boolean inherited;
        final MethodDeclaration declaration;
        final List<CallRef> calls = new ArrayList<>();
        final List<CallRef> calledBy = new ArrayList<>();

        MethodBuilder(String id, String name, String signature, int line, boolean inherited,
                      MethodDeclaration declaration) {
            this.id = id;
            this.name = name;
            this.signature = signature;
            this.line = line;
            this.inherited = inherited;
            this.declaration = declaration;
        }

        MethodInfo build() {
            return new MethodInfo(id, name, signature, line, inherited, List.copyOf(calls), List.copyOf(calledBy));
        }
    }

    private static final class ComponentBuilder {
        final SourceType type;
        final ComponentKind kind;
        final String detectedBy;
        final boolean interfaceType;
        final List<String> implementsIds = new ArrayList<>();
        final List<String> implementedByIds = new ArrayList<>();
        final List<InjectionRef> dependsOn = new ArrayList<>();
        final List<InjectionRef> usedBy = new ArrayList<>();
        final Set<String> externalDependencies = new TreeSet<>();
        final Map<String, MethodBuilder> methods = new LinkedHashMap<>();
        // field name -> declared type, own and inherited from project superclasses
        final Map<String, String> fieldTypes = new HashMap<>();
        JpaExtractor.SpringDataBase springData;

        ComponentBuilder(SourceType type, ComponentKind kind, String detectedBy) {
            this.type = type;
            this.kind = kind;
            this.detectedBy = detectedBy;
            this.interfaceType = type.declaration() instanceof ClassOrInterfaceDeclaration c && c.isInterface();
        }

        String id() {
            return type.fqn();
        }

        Component build() {
            return new Component(type.fqn(), type.simpleName(), type.packageName(), type.file(),
                    type.declaration().getBegin().map(p -> p.line).orElse(0), kind, detectedBy, interfaceType,
                    Annotations.simpleNames(type.declaration()), List.copyOf(implementsIds),
                    List.copyOf(implementedByIds), List.copyOf(dependsOn), List.copyOf(usedBy),
                    List.copyOf(externalDependencies),
                    methods.values().stream().map(MethodBuilder::build).toList());
        }
    }

    public ArchitectureModel analyze(JavaSourceIndex index) {
        return analyze(index, OpenApiSpecs.empty());
    }

    public ArchitectureModel analyze(JavaSourceIndex index, OpenApiSpecs openApiSpecs) {
        List<String> warnings = new ArrayList<>(openApiSpecs.warnings());
        Map<String, ComponentBuilder> components = new LinkedHashMap<>();
        for (SourceType type : index.types()) {
            classify(type, index).ifPresent(c -> components.put(type.fqn(), new ComponentBuilder(type, c.kind(), c.detectedBy())));
        }
        linkInterfaces(components, index);
        components.values().forEach(c -> c.springData = JpaExtractor.springDataBase(c.type, index).orElse(null));
        components.values().forEach(c -> collectMethodsAndFields(c, index));
        components.values().forEach(c -> resolveInjections(c, components, index));
        components.values().forEach(c -> resolveCalls(c, components, index));

        List<Endpoint> endpoints = components.values().stream()
                .filter(c -> c.kind == CONTROLLER && !c.interfaceType)
                .flatMap(c -> EndpointExtractor.extract(c.type, index, openApiSpecs, warnings).stream())
                .toList();
        List<EntityInfo> entities = components.values().stream()
                .filter(c -> ENTITY_KINDS.contains(c.kind))
                .map(c -> JpaExtractor.entity(c.type, c.kind, index))
                .toList();
        List<JpaRepositoryInfo> repositories = components.values().stream()
                .filter(c -> c.springData != null)
                .map(c -> JpaExtractor.repository(c.type, c.springData, index))
                .toList();

        List<Component> built = components.values().stream()
                .sorted(Comparator.comparing((ComponentBuilder c) -> c.kind).thenComparing(ComponentBuilder::id))
                .map(ComponentBuilder::build)
                .toList();

        Map<ComponentKind, Integer> byKind = new EnumMap<>(ComponentKind.class);
        built.forEach(c -> byKind.merge(c.kind(), 1, Integer::sum));
        ArchitectureSummary summary = new ArchitectureSummary(index.fileCount(), built.size(), byKind,
                endpoints.size(), (int) entities.stream().filter(e -> e.kind() == ENTITY).count(),
                repositories.size(), index.errors().size());

        return new ArchitectureModel(summary, built, endpoints, entities, repositories,
                relations(components, entities, repositories), index.errors(), warnings);
    }

    private Optional<Classification> classify(SourceType type, JavaSourceIndex index) {
        TypeDeclaration<?> declaration = type.declaration();
        if (declaration instanceof AnnotationDeclaration) {
            return Optional.empty();
        }
        List<String> annotations = Annotations.simpleNames(declaration);
        for (Map.Entry<String, ComponentKind> entry : KIND_BY_ANNOTATION) {
            if (annotations.contains(entry.getKey())) {
                if (entry.getValue() == CONFIGURATION && declaresSecurityFilterChain(declaration)) {
                    return Optional.of(new Classification(SECURITY_CONFIGURATION, "annotation:@Configuration+SecurityFilterChain"));
                }
                return Optional.of(new Classification(entry.getValue(), "annotation:@" + entry.getKey()));
            }
        }
        Optional<JpaExtractor.SpringDataBase> springData = JpaExtractor.springDataBase(type, index);
        if (springData.isPresent()) {
            return Optional.of(new Classification(REPOSITORY, "extends:" + springData.get().baseInterface()));
        }
        if (extendsType(declaration, "WebSecurityConfigurerAdapter")) {
            return Optional.of(new Classification(SECURITY_CONFIGURATION, "extends:WebSecurityConfigurerAdapter"));
        }
        return Optional.empty();
    }

    private boolean declaresSecurityFilterChain(TypeDeclaration<?> declaration) {
        return extendsType(declaration, "WebSecurityConfigurerAdapter")
                || declaration.getMethods().stream()
                .map(m -> MethodIds.simpleType(m.getType().asString()))
                .anyMatch(t -> t.equals("SecurityFilterChain") || t.equals("WebSecurityCustomizer"));
    }

    private boolean extendsType(TypeDeclaration<?> declaration, String simpleName) {
        return declaration instanceof ClassOrInterfaceDeclaration c
                && c.getExtendedTypes().stream().anyMatch(t -> t.getNameAsString().equals(simpleName));
    }

    /**
     * Project interfaces implemented (or, for interfaces such as Spring Data repositories, extended)
     * by a component become components of the same kind, so that injections declared with the
     * interface can be routed to the implementation.
     */
    private void linkInterfaces(Map<String, ComponentBuilder> components, JavaSourceIndex index) {
        for (ComponentBuilder component : List.copyOf(components.values())) {
            if (!(component.type.declaration() instanceof ClassOrInterfaceDeclaration declaration)) {
                continue;
            }
            List<ClassOrInterfaceType> supertypes = component.interfaceType
                    ? declaration.getExtendedTypes()
                    : declaration.getImplementedTypes();
            for (ClassOrInterfaceType implemented : supertypes) {
                index.resolve(implemented.getNameWithScope(), component.type).ifPresent(iface -> {
                    ComponentBuilder ifaceComponent = components.computeIfAbsent(iface.fqn(), k ->
                            new ComponentBuilder(iface, component.kind, "implemented-by:" + component.type.simpleName()));
                    component.implementsIds.add(iface.fqn());
                    ifaceComponent.implementedByIds.add(component.id());
                });
            }
        }
    }

    private void collectMethodsAndFields(ComponentBuilder component, JavaSourceIndex index) {
        for (MethodDeclaration method : component.type.declaration().getMethods()) {
            String id = MethodIds.of(component.id(), method);
            component.methods.put(id, new MethodBuilder(id, method.getNameAsString(), MethodIds.signature(method),
                    method.getBegin().map(p -> p.line).orElse(0), false, method));
        }
        SourceType current = component.type;
        for (int depth = 0; current != null && depth <= MAX_HIERARCHY_DEPTH; depth++) {
            for (FieldDeclaration field : current.declaration().getFields()) {
                if (!field.isStatic()) {
                    field.getVariables().forEach(v -> component.fieldTypes.putIfAbsent(v.getNameAsString(), v.getType().asString()));
                }
            }
            current = JpaExtractor.superclass(current, index).orElse(null);
        }
    }

    private void resolveInjections(ComponentBuilder component, Map<String, ComponentBuilder> components,
                                   JavaSourceIndex index) {
        Set<String> seen = new HashSet<>();
        for (InjectionPoint point : injectionPoints(component.type.declaration())) {
            Optional<SourceType> declared = index.resolve(point.typeName(), component.type);
            ComponentBuilder target = declared.map(t -> components.get(t.fqn())).map(t -> implementationOf(t, components)).orElse(null);
            if (target == null) {
                String simple = MethodIds.simpleType(point.typeName());
                if (!NON_BEAN_TYPES.contains(simple) && Character.isUpperCase(simple.charAt(0))) {
                    component.externalDependencies.add(simple);
                }
                continue;
            }
            if (!seen.add(point.name() + "->" + target.id())) {
                continue;
            }
            String declaredType = declared.get().fqn();
            component.dependsOn.add(new InjectionRef(target.id(), declaredType, point.via(), point.name()));
            target.usedBy.add(new InjectionRef(component.id(), declaredType, point.via(), point.name()));
        }
    }

    private List<InjectionPoint> injectionPoints(TypeDeclaration<?> declaration) {
        if (!(declaration instanceof ClassOrInterfaceDeclaration type) || type.isInterface()) {
            return List.of();
        }
        List<InjectionPoint> points = new ArrayList<>();
        List<ConstructorDeclaration> constructors = type.getConstructors();
        List<ConstructorDeclaration> injecting = constructors.size() == 1
                ? constructors
                : constructors.stream().filter(c -> Annotations.find(c, INJECTION_ANNOTATIONS).isPresent()).toList();
        for (ConstructorDeclaration constructor : injecting) {
            for (Parameter parameter : constructor.getParameters()) {
                if (!Annotations.has(parameter, "Value")) {
                    points.add(new InjectionPoint(parameter.getType().asString(), "CONSTRUCTOR", parameter.getNameAsString()));
                }
            }
        }

        boolean lombokAll = Annotations.has(type, "AllArgsConstructor");
        boolean lombokRequired = Annotations.has(type, "RequiredArgsConstructor");
        for (FieldDeclaration field : type.getFields()) {
            if (field.isStatic() || Annotations.has(field, "Value")) {
                continue;
            }
            for (VariableDeclarator variable : field.getVariables()) {
                if (Annotations.find(field, INJECTION_ANNOTATIONS).isPresent()) {
                    points.add(new InjectionPoint(variable.getType().asString(), "FIELD", variable.getNameAsString()));
                } else if (constructors.isEmpty() && variable.getInitializer().isEmpty()
                        && (lombokAll || (lombokRequired && (field.isFinal() || Annotations.has(field, "NonNull"))))) {
                    points.add(new InjectionPoint(variable.getType().asString(), "LOMBOK_CONSTRUCTOR", variable.getNameAsString()));
                }
            }
        }

        for (MethodDeclaration method : type.getMethods()) {
            if (Annotations.find(method, INJECTION_ANNOTATIONS).isPresent() && method.getParameters().size() == 1) {
                Parameter parameter = method.getParameter(0);
                points.add(new InjectionPoint(parameter.getType().asString(), "SETTER", parameter.getNameAsString()));
            }
        }
        return points;
    }

    /**
     * An interface with exactly one implementation is routed to it, as Spring would inject it.
     */
    private ComponentBuilder implementationOf(ComponentBuilder component, Map<String, ComponentBuilder> components) {
        if (component.interfaceType && component.implementedByIds.size() == 1) {
            return components.getOrDefault(component.implementedByIds.getFirst(), component);
        }
        return component;
    }

    private void resolveCalls(ComponentBuilder component, Map<String, ComponentBuilder> components,
                              JavaSourceIndex index) {
        for (MethodBuilder method : List.copyOf(component.methods.values())) {
            if (method.declaration == null || method.declaration.getBody().isEmpty()) {
                continue;
            }
            Map<String, String> scopeTypes = new HashMap<>(component.fieldTypes);
            method.declaration.getParameters().forEach(p -> scopeTypes.put(p.getNameAsString(), p.getType().asString()));
            method.declaration.findAll(VariableDeclarator.class).forEach(v -> {
                if (!v.getType().isVarType()) {
                    scopeTypes.put(v.getNameAsString(), v.getType().asString());
                }
            });

            // execution order: arguments run before the call that contains them, so sort by where each call ends
            List<MethodCallExpr> callsInOrder = method.declaration.findAll(MethodCallExpr.class).stream()
                    .sorted(Comparator.comparing((MethodCallExpr c) -> c.getEnd().map(p -> p.line).orElse(0))
                            .thenComparing(c -> c.getEnd().map(p -> p.column).orElse(0)))
                    .toList();
            for (MethodCallExpr call : callsInOrder) {
                ComponentBuilder declaredTarget = callTarget(call, component, scopeTypes, components, index);
                // entity getters/setters are noise in the flows; entities are reached through repositories
                if (declaredTarget == null || (declaredTarget != component && ENTITY_KINDS.contains(declaredTarget.kind))) {
                    continue;
                }
                ComponentBuilder target = implementationOf(declaredTarget, components);
                int arguments = call.getArguments().size();
                Optional<Map.Entry<MethodBuilder, Boolean>> callee = findMethod(target, call.getNameAsString(), arguments);
                if (callee.isEmpty() && target != declaredTarget) {
                    callee = findMethod(declaredTarget, call.getNameAsString(), arguments);
                    target = declaredTarget;
                }
                if (callee.isEmpty() && target.springData != null) {
                    String id = MethodIds.inherited(target.id(), call.getNameAsString());
                    MethodBuilder inherited = target.methods.computeIfAbsent(id, k ->
                            new MethodBuilder(k, call.getNameAsString(), call.getNameAsString() + "(..)", 0, true, null));
                    callee = Optional.of(Map.entry(inherited, false));
                }
                if (callee.isEmpty()) {
                    continue;
                }
                MethodBuilder calleeMethod = callee.get().getKey();
                boolean ambiguous = callee.get().getValue();
                int line = call.getBegin().map(p -> p.line).orElse(0);
                method.calls.add(new CallRef(calleeMethod.id, target.id(), line, ambiguous));
                calleeMethod.calledBy.add(new CallRef(method.id, component.id(), line, ambiguous));
            }
        }
    }

    private ComponentBuilder callTarget(MethodCallExpr call, ComponentBuilder component, Map<String, String> scopeTypes,
                                        Map<String, ComponentBuilder> components, JavaSourceIndex index) {
        Optional<Expression> scope = call.getScope();
        if (scope.isEmpty() || scope.get() instanceof ThisExpr) {
            return component;
        }
        String typeName = null;
        if (scope.get() instanceof NameExpr name) {
            typeName = scopeTypes.get(name.getNameAsString());
        } else if (scope.get() instanceof FieldAccessExpr field && field.getScope() instanceof ThisExpr) {
            typeName = component.fieldTypes.get(field.getNameAsString());
        }
        if (typeName == null) {
            return null;
        }
        return index.resolve(typeName, component.type).map(t -> components.get(t.fqn())).orElse(null);
    }

    /**
     * Matches by name and number of arguments; the boolean is true when several overloads matched.
     */
    private Optional<Map.Entry<MethodBuilder, Boolean>> findMethod(ComponentBuilder target, String name, int arguments) {
        List<MethodBuilder> matches = target.methods.values().stream()
                .filter(m -> m.name.equals(name))
                .filter(m -> m.declaration == null || accepts(m.declaration, arguments))
                .toList();
        if (matches.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(Map.entry(matches.getFirst(), matches.size() > 1));
    }

    private boolean accepts(MethodDeclaration method, int arguments) {
        int parameters = method.getParameters().size();
        boolean varArgs = parameters > 0 && method.getParameter(parameters - 1).isVarArgs();
        return parameters == arguments || (varArgs && arguments >= parameters - 1);
    }

    private List<Relation> relations(Map<String, ComponentBuilder> components, List<EntityInfo> entities,
                                     List<JpaRepositoryInfo> repositories) {
        Map<List<String>, Integer> counts = new LinkedHashMap<>();
        for (ComponentBuilder component : components.values()) {
            component.dependsOn.forEach(d -> counts.merge(List.of(component.id(), d.componentId(), "INJECTS"), 1, Integer::sum));
            component.implementsIds.forEach(i -> counts.merge(List.of(component.id(), i, "IMPLEMENTS"), 1, Integer::sum));
            component.methods.values().forEach(m -> m.calls.stream()
                    .filter(c -> !c.componentId().equals(component.id()))
                    .forEach(c -> counts.merge(List.of(component.id(), c.componentId(), "CALLS"), 1, Integer::sum)));
        }
        repositories.stream()
                .filter(r -> r.entityId() != null)
                .forEach(r -> counts.merge(List.of(r.componentId(), r.entityId(), "MANAGES_ENTITY"), 1, Integer::sum));
        for (EntityInfo entity : entities) {
            entity.associations().stream()
                    .filter(a -> a.targetEntityId() != null && a.field() != null)
                    .filter(a -> entity.fields().stream().anyMatch(f -> f.name().equals(a.field()) && f.declaredIn().equals(entity.componentId())))
                    .forEach(a -> counts.merge(List.of(entity.componentId(), a.targetEntityId(), "ASSOCIATION"), 1, Integer::sum));
            if (entity.superclassId() != null) {
                counts.merge(List.of(entity.componentId(), entity.superclassId(), "EXTENDS"), 1, Integer::sum);
            }
        }
        return counts.entrySet().stream()
                .map(e -> new Relation(e.getKey().get(0), e.getKey().get(1), e.getKey().get(2), e.getValue()))
                .collect(Collectors.toList());
    }
}
