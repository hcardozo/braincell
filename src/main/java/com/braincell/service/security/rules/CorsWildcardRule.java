package com.braincell.service.security.rules;

import com.braincell.model.security.SecurityCategory;
import com.braincell.model.security.SecurityFinding;
import com.braincell.model.security.Severity;
import com.braincell.service.architecture.Annotations;
import com.braincell.service.security.Findings;
import com.braincell.service.security.SecurityContext;
import com.braincell.service.security.SecurityRule;
import com.braincell.service.source.ConfigIndex;
import com.braincell.service.source.ConfigIndex.ConfigProperty;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.BooleanLiteralExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * SEC-04: CORS open to any origin. Note that {@code @CrossOrigin} without origins allows every origin.
 */
@Component
public class CorsWildcardRule implements SecurityRule {

    static final String ID = "SEC-04";

    private static final Set<String> ORIGIN_METHODS = Set.of(
            "allowedOrigins", "allowedOriginPatterns", "addAllowedOrigin", "addAllowedOriginPattern",
            "setAllowedOrigins", "setAllowedOriginPatterns");

    private static final String RECOMMENDATION = "Declarar explícitamente los orígenes permitidos (dominios del"
            + " frontend) y no combinar orígenes abiertos con credenciales.";

    @Override
    public List<SecurityFinding> evaluate(SecurityContext context) {
        List<SecurityFinding> findings = new ArrayList<>();
        for (Map.Entry<String, CompilationUnit> unit : context.sources().units().entrySet()) {
            boolean credentials = unit.getValue().findAll(MethodCallExpr.class).stream()
                    .filter(m -> m.getNameAsString().equals("allowCredentials") || m.getNameAsString().equals("setAllowCredentials"))
                    .anyMatch(m -> !m.getArguments().isEmpty() && m.getArgument(0) instanceof BooleanLiteralExpr b && b.getValue());

            for (AnnotationExpr annotation : unit.getValue().findAll(AnnotationExpr.class)) {
                if (!Annotations.simpleName(annotation).equals("CrossOrigin")) {
                    continue;
                }
                TypeDeclaration<?> owner = annotation.findAncestor(TypeDeclaration.class).orElse(null);
                List<String> origins = new ArrayList<>();
                Annotations.attribute(annotation, "origins").ifPresent(e -> origins.addAll(Annotations.strings(e, owner)));
                Annotations.attribute(annotation, "value").ifPresent(e -> origins.addAll(Annotations.strings(e, owner)));
                Annotations.attribute(annotation, "originPatterns").ifPresent(e -> origins.addAll(Annotations.strings(e, owner)));
                boolean annotationCredentials = Annotations.stringAttribute(annotation, "allowCredentials")
                        .map(Findings::isTrue).orElse(false);
                if (!origins.isEmpty() && !origins.contains("*")) {
                    continue;
                }
                String title = origins.isEmpty()
                        ? "@CrossOrigin sin origins: permite cualquier origen"
                        : "@CrossOrigin abierto a cualquier origen (\"*\")";
                findings.add(new SecurityFinding(ID, title, annotationCredentials ? Severity.HIGH : Severity.MEDIUM,
                        SecurityCategory.WEB, unit.getKey(), SecurityContext.line(annotation),
                        Findings.snippet(annotation), RECOMMENDATION, context.componentIdAt(annotation)));
            }

            for (MethodCallExpr call : unit.getValue().findAll(MethodCallExpr.class)) {
                if (!ORIGIN_METHODS.contains(call.getNameAsString())) {
                    continue;
                }
                boolean wildcard = call.getArguments().stream()
                        .flatMap(a -> a.findAll(StringLiteralExpr.class).stream())
                        .anyMatch(s -> s.getValue().equals("*"));
                if (wildcard) {
                    findings.add(new SecurityFinding(ID, "Configuración CORS abierta a cualquier origen (\"*\")",
                            credentials ? Severity.HIGH : Severity.MEDIUM, SecurityCategory.WEB, unit.getKey(),
                            SecurityContext.line(call), Findings.snippet(call), RECOMMENDATION,
                            context.componentIdAt(call)));
                }
            }
        }

        for (ConfigProperty property : context.config().all()) {
            String key = ConfigIndex.canonical(property.key());
            if ((key.endsWith("allowedorigins") || key.endsWith("allowedoriginpatterns"))
                    && Arrays.stream(property.value().split(",")).map(String::strip).anyMatch("*"::equals)) {
                findings.add(Findings.config(ID, "CORS abierto a cualquier origen en la configuración",
                        property.testResource() ? Severity.INFO : Severity.MEDIUM, SecurityCategory.WEB, property,
                        property.key() + "=" + property.value(), RECOMMENDATION));
            }
        }
        return findings;
    }
}
