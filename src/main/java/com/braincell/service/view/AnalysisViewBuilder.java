package com.braincell.service.view;

import com.braincell.model.DependencySecurityReport;
import com.braincell.model.MavenModule;
import com.braincell.model.architecture.*;
import com.braincell.model.view.*;
import com.braincell.service.source.ConfigIndex;
import com.braincell.service.source.ConfigIndex.ConfigProperty;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Builds the grouped views (one per UI section) from the normalized model.
 */
@Service
public class AnalysisViewBuilder {

    static final int MAX_FLOW_DEPTH = 6;

    private static final Set<String> JDBC_DRIVERS = Set.of(
            "org.postgresql:postgresql", "com.mysql:mysql-connector-j", "mysql:mysql-connector-java",
            "org.mariadb.jdbc:mariadb-java-client", "com.h2database:h2", "com.microsoft.sqlserver:mssql-jdbc",
            "com.oracle.database.jdbc:ojdbc8", "com.oracle.database.jdbc:ojdbc11", "org.hsqldb:hsqldb",
            "org.apache.derby:derby", "org.xerial:sqlite-jdbc", "org.postgresql:r2dbc-postgresql",
            "io.asyncer:r2dbc-mysql", "org.mongodb:mongodb-driver-sync");

    public AnalysisViews build(ArchitectureModel architecture, List<String> files, ConfigIndex config,
                               List<MavenModule> modules, DependencySecurityReport dependencySecurity) {
        List<ControllerFlows> flows = endpointFlows(architecture);
        DataLayerView dataLayer = dataLayer(architecture, flows, files, config, modules);
        DependenciesView dependencies = modules.isEmpty() ? null : new DependenciesView(modules, dependencySecurity);
        return new AnalysisViews(flows, dataLayer, dependencies);
    }

    private List<ControllerFlows> endpointFlows(ArchitectureModel architecture) {
        Map<String, Component> components = architecture.components().stream()
                .collect(Collectors.toMap(Component::id, Function.identity()));
        Map<String, MethodInfo> methods = new HashMap<>();
        Map<String, String> componentByMethod = new HashMap<>();
        for (Component component : architecture.components()) {
            for (MethodInfo method : component.methods()) {
                methods.put(method.id(), method);
                componentByMethod.put(method.id(), component.id());
            }
        }
        Map<String, String> entityByRepository = architecture.repositories().stream()
                .filter(r -> r.entityId() != null)
                .collect(Collectors.toMap(JpaRepositoryInfo::componentId, JpaRepositoryInfo::entityId, (a, b) -> a,
                        HashMap::new));
        // a repository interface with several implementations manages the entity they agree on
        for (Component component : architecture.components()) {
            if (component.interfaceType() && !entityByRepository.containsKey(component.id())) {
                Set<String> entities = component.implementedByIds().stream()
                        .map(entityByRepository::get)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet());
                if (entities.size() == 1) {
                    entityByRepository.put(component.id(), entities.iterator().next());
                }
            }
        }

        Map<String, List<EndpointFlow>> byController = new LinkedHashMap<>();
        for (Endpoint endpoint : architecture.endpoints()) {
            Set<String> reachedComponents = new LinkedHashSet<>();
            Set<String> reachedEntities = new LinkedHashSet<>();
            FlowNode flow = node(endpoint.handlerMethodId(), 0, line(methods.get(endpoint.handlerMethodId())),
                    new ArrayDeque<>(), methods, componentByMethod, components, entityByRepository,
                    reachedComponents, reachedEntities);
            byController.computeIfAbsent(endpoint.controllerId(), k -> new ArrayList<>())
                    .add(new EndpointFlow(endpoint.id(), endpoint.httpMethod(), endpoint.path(),
                            List.copyOf(reachedComponents), List.copyOf(reachedEntities), flow));
        }

        return byController.entrySet().stream()
                .map(e -> new ControllerFlows(e.getKey(),
                        Optional.ofNullable(components.get(e.getKey())).map(Component::name).orElse(e.getKey()),
                        e.getValue()))
                .toList();
    }

    private FlowNode node(String methodId, int depth, int line, Deque<String> path, Map<String, MethodInfo> methods,
                          Map<String, String> componentByMethod, Map<String, Component> components,
                          Map<String, String> entityByRepository, Set<String> reachedComponents,
                          Set<String> reachedEntities) {
        MethodInfo method = methods.get(methodId);
        String componentId = componentByMethod.get(methodId);
        Component component = components.get(componentId);
        if (componentId != null) {
            reachedComponents.add(componentId);
        }

        String entity = entityByRepository.get(componentId);
        List<String> entities = entity == null ? List.of() : List.of(entity);
        if (entity != null) {
            reachedEntities.add(entity);
        }

        String name = method == null ? methodId : method.signature();
        boolean inherited = method != null && method.inherited();
        ComponentKind kind = component == null ? null : component.kind();
        List<String> implementations = component != null && component.interfaceType() && component.implementedByIds().size() > 1
                ? component.implementedByIds()
                : List.of();
        if (path.contains(methodId)) {
            return new FlowNode(methodId, componentId, kind, name, line, inherited, entities, implementations,
                    true, false, List.of());
        }
        if (method == null || method.calls().isEmpty()) {
            return new FlowNode(methodId, componentId, kind, name, line, inherited, entities, implementations,
                    false, false, List.of());
        }
        if (depth >= MAX_FLOW_DEPTH) {
            return new FlowNode(methodId, componentId, kind, name, line, inherited, entities, implementations,
                    false, true, List.of());
        }

        path.push(methodId);
        List<FlowNode> children = new ArrayList<>();
        for (CallRef call : method.calls()) {
            children.add(node(call.methodId(), depth + 1, call.line(), path, methods, componentByMethod, components,
                    entityByRepository, reachedComponents, reachedEntities));
        }
        path.pop();
        return new FlowNode(methodId, componentId, kind, name, line, inherited, entities, implementations,
                false, false, children);
    }

    private int line(MethodInfo method) {
        return method == null ? 0 : method.line();
    }

    private DataLayerView dataLayer(ArchitectureModel architecture, List<ControllerFlows> flows, List<String> files,
                                    ConfigIndex config, List<MavenModule> modules) {
        Map<String, Set<String>> endpointsByEntity = new LinkedHashMap<>();
        for (ControllerFlows controller : flows) {
            for (EndpointFlow endpoint : controller.endpoints()) {
                endpoint.entities().forEach(e -> endpointsByEntity.computeIfAbsent(e, k -> new LinkedHashSet<>()).add(endpoint.endpointId()));
            }
        }
        List<EntityUsage> usage = architecture.entities().stream()
                .filter(e -> e.kind() == ComponentKind.ENTITY)
                .map(e -> new EntityUsage(e.componentId(),
                        architecture.repositories().stream()
                                .filter(r -> e.componentId().equals(r.entityId()))
                                .map(JpaRepositoryInfo::componentId)
                                .toList(),
                        List.copyOf(endpointsByEntity.getOrDefault(e.componentId(), Set.of()))))
                .toList();

        List<SqlFile> sqlFiles = files.stream()
                .filter(f -> !f.startsWith("target/") && !f.contains("/target/"))
                .filter(f -> f.endsWith(".sql") || f.contains("db/changelog/"))
                .map(f -> new SqlFile(f, f.contains("db/migration/") ? "FLYWAY_MIGRATION"
                        : f.contains("db/changelog/") ? "LIQUIBASE_CHANGELOG" : "SCRIPT"))
                .toList();

        List<String> drivers = modules.stream()
                .flatMap(m -> m.dependencies().stream())
                .filter(d -> JDBC_DRIVERS.contains(d.coordinates()))
                .map(d -> d.coordinates() + (d.resolvedVersion() == null ? "" : ":" + d.resolvedVersion()))
                .distinct()
                .toList();

        return new DataLayerView(architecture.entities(), architecture.repositories(), usage,
                datasources(config), sqlFiles, drivers);
    }

    private List<DatasourceConfig> datasources(ConfigIndex config) {
        Map<List<String>, Map<String, String>> byFileAndProfile = new LinkedHashMap<>();
        for (ConfigProperty property : config.all()) {
            String key = ConfigIndex.canonical(property.key());
            String field = switch (key) {
                case "spring.datasource.url", "spring.datasource.jdbcurl", "spring.r2dbc.url" -> "url";
                case "spring.datasource.username", "spring.r2dbc.username" -> "username";
                case "spring.datasource.driverclassname" -> "driver";
                case "spring.jpa.hibernate.ddlauto" -> "ddlAuto";
                case "spring.jpa.databaseplatform", "spring.jpa.properties.hibernate.dialect" -> "dialect";
                default -> null;
            };
            if (field != null) {
                byFileAndProfile.computeIfAbsent(Arrays.asList(property.file(), property.profile()), k -> new HashMap<>())
                        .put(field, property.value());
            }
        }
        return byFileAndProfile.entrySet().stream()
                .map(e -> new DatasourceConfig(e.getKey().get(0), e.getKey().get(1),
                        ConfigIndex.maskUrlCredentials(e.getValue().get("url")), e.getValue().get("username"),
                        e.getValue().get("driver"), e.getValue().get("ddlAuto"), e.getValue().get("dialect")))
                .toList();
    }
}
