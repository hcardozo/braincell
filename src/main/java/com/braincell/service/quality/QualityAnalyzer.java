package com.braincell.service.quality;

import com.braincell.model.architecture.ArchitectureModel;
import com.braincell.model.architecture.Component;
import com.braincell.model.architecture.ComponentKind;
import com.braincell.model.architecture.InjectionRef;
import com.braincell.model.quality.*;
import com.braincell.model.security.Severity;
import com.braincell.service.source.JavaSourceIndex;
import com.braincell.service.source.JavaSourceIndex.SourceType;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.stmt.BlockStmt;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

import static com.braincell.model.quality.QualityDimension.ARCHITECTURE;
import static com.braincell.model.quality.QualityDimension.CODE;

/**
 * Code Quality Analyzer: size, complexity and duplication of the code, and layering, cycles and coupling
 * of the Spring components. Every finding carries the measured value and the threshold it exceeded, so the
 * BrainCell Score can point each lost point to a concrete finding.
 */
@Service
public class QualityAnalyzer {

    private static final Set<ComponentKind> WEB = EnumSet.of(ComponentKind.CONTROLLER, ComponentKind.CONTROLLER_ADVICE);

    private final QualityThresholds limits;

    public QualityAnalyzer() {
        this(QualityThresholds.defaults());
    }

    public QualityAnalyzer(QualityThresholds limits) {
        this.limits = limits;
    }

    private record MethodMeasure(String typeId, String file, CallableDeclaration<?> declaration, int lines,
                                 int complexity) {}

    public QualityReport analyze(JavaSourceIndex sources, ArchitectureModel architecture) {
        Map<String, Component> components = architecture.components().stream()
                .collect(Collectors.toMap(Component::id, c -> c, (a, b) -> a, LinkedHashMap::new));
        List<QualityFinding> findings = new ArrayList<>();
        List<ClassMetrics> classes = new ArrayList<>();
        List<MethodMeasure> methods = new ArrayList<>();

        for (SourceType type : sources.types()) {
            TypeDeclaration<?> declaration = type.declaration();
            if (!declaration.isTopLevelType() || isGenerated(declaration)) {
                continue;
            }
            List<MethodMeasure> own = measureMethods(type);
            methods.addAll(own);
            classes.add(classMetrics(type, own, components.get(type.fqn())));
        }

        classes.forEach(c -> checkClassSize(c, findings));
        methods.forEach(m -> checkMethod(m, findings));
        int duplicatedBlocks = checkDuplicates(methods, findings);
        components.values().forEach(c -> {
            checkFieldInjection(c, findings);
            checkLayers(c, components, findings);
            checkCoupling(c, findings);
        });
        List<List<String>> cycles = new CycleFinder(components).cycles();
        cycles.forEach(cycle -> findings.add(cycleFinding(cycle, components)));

        findings.sort(Comparator.comparing(QualityFinding::severity)
                .thenComparing(QualityFinding::ruleId)
                .thenComparing(f -> Objects.toString(f.file(), ""))
                .thenComparingInt(QualityFinding::line));

        return new QualityReport(summary(classes, methods, duplicatedBlocks, cycles, findings),
                hotspots(classes), cycles, findings);
    }

    // ---------------------------------------------------------------- metrics

    private static boolean isGenerated(TypeDeclaration<?> declaration) {
        return declaration.getAnnotations().stream().anyMatch(a -> a.getNameAsString().endsWith("Generated"));
    }

    private static List<MethodMeasure> measureMethods(SourceType type) {
        List<MethodMeasure> measures = new ArrayList<>();
        for (CallableDeclaration<?> callable : type.declaration().findAll(CallableDeclaration.class)) {
            Optional<BlockStmt> body = body(callable);
            if (body.isEmpty()) {
                continue; // abstract and interface methods
            }
            String owner = callable.findAncestor(TypeDeclaration.class)
                    .flatMap(t -> ((TypeDeclaration<?>) t).getFullyQualifiedName())
                    .orElse(type.fqn());
            measures.add(new MethodMeasure(owner, type.file(), callable,
                    CodeMetrics.linesOfCode(callable), CodeMetrics.cyclomaticComplexity(body.get())));
        }
        return measures;
    }

    private static Optional<BlockStmt> body(CallableDeclaration<?> callable) {
        return switch (callable) {
            case MethodDeclaration method -> method.getBody();
            case ConstructorDeclaration constructor -> Optional.of(constructor.getBody());
            default -> Optional.empty();
        };
    }

    private static ClassMetrics classMetrics(SourceType type, List<MethodMeasure> methods, Component component) {
        int max = methods.stream().mapToInt(MethodMeasure::complexity).max().orElse(0);
        double average = round(methods.stream().mapToInt(MethodMeasure::complexity).average().orElse(0));
        int dependencies = component == null ? 0 : dependencyCount(component);
        int dependents = component == null ? 0
                : (int) component.usedBy().stream().map(InjectionRef::componentId).distinct().count();
        return new ClassMetrics(type.fqn(), type.file(), line(type.declaration()),
                CodeMetrics.linesOfCode(type.declaration()), methods.size(), max, average, dependencies, dependents);
    }

    private static int dependencyCount(Component component) {
        return (int) component.dependsOn().stream().map(InjectionRef::componentId).distinct().count()
                + component.externalDependencies().size();
    }

    // ---------------------------------------------------------------- code rules

    private void checkClassSize(ClassMetrics c, List<QualityFinding> findings) {
        if (c.linesOfCode() > limits.classLinesWarn()) {
            Severity severity = c.linesOfCode() > limits.classLinesHigh() ? Severity.HIGH : Severity.MEDIUM;
            findings.add(new QualityFinding("QUA-01", "Clase demasiado extensa", severity, CODE, c.file(), c.line(),
                    c.linesOfCode() + " líneas de código (máximo " + limits.classLinesWarn() + ")",
                    "Divida la clase según sus responsabilidades; suele indicar que hace más de una cosa.",
                    c.id()));
        }
    }

    private void checkMethod(MethodMeasure m, List<QualityFinding> findings) {
        String name = simpleName(m.typeId()) + "#" + m.declaration().getSignature().asString();
        if (m.lines() > limits.methodLinesWarn()) {
            Severity severity = m.lines() > limits.methodLinesHigh() ? Severity.MEDIUM : Severity.LOW;
            findings.add(new QualityFinding("QUA-02", "Método demasiado extenso", severity, CODE, m.file(),
                    line(m.declaration()),
                    name + ": " + m.lines() + " líneas de código (máximo " + limits.methodLinesWarn() + ")",
                    "Extraiga los pasos del método en métodos privados con nombres que expliquen lo que hacen.",
                    m.typeId()));
        }
        if (m.complexity() > limits.complexityWarn()) {
            Severity severity = m.complexity() > limits.complexityHigh() ? Severity.HIGH : Severity.MEDIUM;
            findings.add(new QualityFinding("QUA-03", "Complejidad ciclomática alta", severity, CODE, m.file(),
                    line(m.declaration()),
                    name + ": complejidad " + m.complexity() + " (máximo " + limits.complexityWarn() + ")",
                    "Reduzca las ramas: extraiga condiciones a métodos, use retornos tempranos o polimorfismo. "
                            + "Cada camino adicional es un caso de prueba más.",
                    m.typeId()));
        }
    }

    /**
     * Basic duplication: methods whose bodies are identical once comments and formatting are ignored.
     */
    private int checkDuplicates(List<MethodMeasure> methods, List<QualityFinding> findings) {
        Map<String, List<MethodMeasure>> byBody = new LinkedHashMap<>();
        for (MethodMeasure m : methods) {
            body(m.declaration())
                    .filter(b -> CodeMetrics.linesOfCode(b) >= limits.duplicateMinLines())
                    .ifPresent(b -> byBody.computeIfAbsent(CodeMetrics.normalized(b), k -> new ArrayList<>()).add(m));
        }
        int groups = 0;
        for (List<MethodMeasure> copies : byBody.values()) {
            if (copies.size() < 2) {
                continue;
            }
            groups++;
            MethodMeasure first = copies.getFirst();
            String where = copies.stream()
                    .map(m -> simpleName(m.typeId()) + "#" + m.declaration().getNameAsString() + " (línea "
                            + line(m.declaration()) + ")")
                    .collect(Collectors.joining(", "));
            findings.add(new QualityFinding("QUA-08", "Código duplicado",
                    copies.size() > 2 ? Severity.MEDIUM : Severity.LOW, CODE, first.file(), line(first.declaration()),
                    copies.size() + " métodos con el mismo cuerpo: " + where,
                    "Extraiga el código común a un único método y reutilícelo; así un cambio no se olvida en una copia.",
                    first.typeId()));
        }
        return groups;
    }

    private static void checkFieldInjection(Component c, List<QualityFinding> findings) {
        List<String> fields = c.dependsOn().stream()
                .filter(i -> "FIELD".equals(i.via()))
                .map(InjectionRef::name)
                .distinct()
                .toList();
        if (!fields.isEmpty()) {
            findings.add(new QualityFinding("QUA-04", "Inyección de dependencias por campo", Severity.LOW, CODE,
                    c.file(), c.line(), c.name() + ": " + String.join(", ", fields),
                    "Use inyección por constructor (campos final): las dependencias quedan explícitas, la clase "
                            + "se puede probar sin Spring y no puede quedar a medio construir.",
                    c.id()));
        }
    }

    // ---------------------------------------------------------------- architecture rules

    private static void checkLayers(Component c, Map<String, Component> components, List<QualityFinding> findings) {
        Set<String> seen = new HashSet<>();
        for (InjectionRef ref : c.dependsOn()) {
            Component target = components.get(ref.componentId());
            if (target == null || !seen.add(target.id())) {
                continue;
            }
            String title = null;
            Severity severity = Severity.MEDIUM;
            String recommendation = null;
            if (WEB.contains(c.kind()) && target.kind() == ComponentKind.REPOSITORY) {
                title = "Controlador accede directo a un repositorio";
                recommendation = "Mueva el acceso a datos a un servicio: allí viven las reglas de negocio y las "
                        + "transacciones, y el controlador solo traduce HTTP.";
            } else if (!WEB.contains(c.kind()) && WEB.contains(target.kind())) {
                title = "Dependencia invertida: un componente depende de un controlador";
                severity = Severity.HIGH;
                recommendation = "Las capas internas no deben conocer la capa web. Mueva la lógica compartida a "
                        + "un servicio.";
            } else if (c.kind() == ComponentKind.REPOSITORY && target.kind() == ComponentKind.SERVICE) {
                title = "Dependencia invertida: un repositorio depende de un servicio";
                severity = Severity.HIGH;
                recommendation = "El repositorio solo debe acceder a datos; la lógica de negocio va en el servicio "
                        + "que lo usa.";
            }
            if (title != null) {
                findings.add(new QualityFinding("QUA-05", title, severity, ARCHITECTURE, c.file(), c.line(),
                        c.name() + " (" + c.kind() + ") → " + target.name() + " (" + target.kind() + ")",
                        recommendation, c.id()));
            }
        }
    }

    private void checkCoupling(Component c, List<QualityFinding> findings) {
        int dependencies = dependencyCount(c);
        if (dependencies > limits.dependenciesWarn()) {
            Severity severity = dependencies > limits.dependenciesHigh() ? Severity.HIGH : Severity.MEDIUM;
            findings.add(new QualityFinding("QUA-07", "Acoplamiento alto", severity, ARCHITECTURE, c.file(), c.line(),
                    c.name() + ": " + dependencies + " dependencias inyectadas (máximo " + limits.dependenciesWarn()
                            + ")",
                    "Demasiadas dependencias suelen indicar varias responsabilidades. Divida el componente o "
                            + "agrupe colaboradores en un servicio de más alto nivel.",
                    c.id()));
        }
    }

    private static QualityFinding cycleFinding(List<String> cycle, Map<String, Component> components) {
        Component first = components.get(cycle.getFirst());
        String path = cycle.stream().map(QualityAnalyzer::simpleName).collect(Collectors.joining(" → "))
                + " → " + simpleName(cycle.getFirst());
        return new QualityFinding("QUA-06", "Dependencia circular entre componentes", Severity.HIGH, ARCHITECTURE,
                first.file(), first.line(), path,
                "Rompa el ciclo extrayendo la parte común a un tercer componente o usando eventos. Los ciclos "
                        + "impiden cambiar o probar un componente sin los demás.",
                first.id());
    }

    // ---------------------------------------------------------------- report

    private QualitySummary summary(List<ClassMetrics> classes, List<MethodMeasure> methods, int duplicatedBlocks,
                                   List<List<String>> cycles, List<QualityFinding> findings) {
        Map<Severity, Integer> bySeverity = new EnumMap<>(Severity.class);
        Arrays.stream(Severity.values()).forEach(s -> bySeverity.put(s, 0));
        Map<QualityDimension, Integer> byDimension = new EnumMap<>(QualityDimension.class);
        Arrays.stream(QualityDimension.values()).forEach(d -> byDimension.put(d, 0));
        Map<String, Integer> byRule = new TreeMap<>();
        findings.forEach(f -> {
            bySeverity.merge(f.severity(), 1, Integer::sum);
            byDimension.merge(f.dimension(), 1, Integer::sum);
            byRule.merge(f.ruleId(), 1, Integer::sum);
        });
        return new QualitySummary(
                classes.size(),
                methods.size(),
                classes.stream().mapToInt(ClassMetrics::linesOfCode).sum(),
                round(methods.stream().mapToInt(MethodMeasure::complexity).average().orElse(0)),
                methods.stream().mapToInt(MethodMeasure::complexity).max().orElse(0),
                (int) methods.stream().filter(m -> m.complexity() > limits.complexityWarn()).count(),
                duplicatedBlocks,
                cycles.size(),
                findings.size(),
                bySeverity, byDimension, byRule);
    }

    private static List<ClassMetrics> hotspots(List<ClassMetrics> classes) {
        return classes.stream()
                .filter(c -> c.methods() > 0)
                .sorted(Comparator.comparingInt(ClassMetrics::maxComplexity)
                        .thenComparingInt(ClassMetrics::linesOfCode)
                        .reversed()
                        .thenComparing(ClassMetrics::id))
                .limit(QualityReport.HOTSPOT_LIMIT)
                .toList();
    }

    private static int line(Node node) {
        return node.getBegin().map(p -> p.line).orElse(0);
    }

    private static String simpleName(String fqn) {
        return fqn.substring(fqn.lastIndexOf('.') + 1);
    }

    private static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }
}
