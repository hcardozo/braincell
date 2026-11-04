package com.braincell.service.security.rules;

import com.braincell.model.MavenModule;
import com.braincell.model.security.SecurityCategory;
import com.braincell.model.security.SecurityFinding;
import com.braincell.model.security.Severity;
import com.braincell.service.security.Findings;
import com.braincell.service.security.SecurityContext;
import com.braincell.service.security.SecurityRule;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * SEC-06: HTTP endpoints without Spring Security, or with Spring Security permitting every request.
 */
@Component
public class MissingSpringSecurityRule implements SecurityRule {

    static final String ID = "SEC-06";

    private static final Set<String> SECURITY_STARTERS = Set.of(
            "spring-boot-starter-security", "spring-boot-starter-oauth2-resource-server",
            "spring-boot-starter-oauth2-client", "spring-boot-starter-oauth2-authorization-server");

    private static final Set<String> MATCHER_METHODS = Set.of(
            "requestMatchers", "antMatchers", "mvcMatchers", "regexMatchers", "securityMatcher");

    @Override
    public List<SecurityFinding> evaluate(SecurityContext context) {
        int endpoints = context.architecture().endpoints().size();
        if (endpoints == 0) {
            return List.of();
        }
        boolean securityDependency = context.hasDependency(d -> d.groupId().equals("org.springframework.security")
                || SECURITY_STARTERS.contains(d.artifactId()));
        boolean securityImports = context.sources().units().values().stream()
                .flatMap(u -> u.getImports().stream())
                .anyMatch(i -> i.getNameAsString().startsWith("org.springframework.security"));

        if (!securityDependency && !securityImports) {
            String file = context.modules().stream().map(MavenModule::path).findFirst().orElse(null);
            return List.of(new SecurityFinding(ID, "La aplicación expone endpoints sin Spring Security",
                    Severity.HIGH, SecurityCategory.AUTHENTICATION, file, 0,
                    endpoints + " endpoints HTTP y ninguna dependencia de Spring Security",
                    "Agregar spring-boot-starter-security y definir un SecurityFilterChain con autenticación"
                            + " y autorización por ruta.",
                    null));
        }

        List<SecurityFinding> findings = new ArrayList<>();
        for (Map.Entry<String, CompilationUnit> unit : context.sources().units().entrySet()) {
            for (MethodCallExpr call : unit.getValue().findAll(MethodCallExpr.class)) {
                if (call.getNameAsString().equals("permitAll") && permitsEverything(call)) {
                    findings.add(new SecurityFinding(ID, "Spring Security permite todas las peticiones sin autenticación",
                            Severity.HIGH, SecurityCategory.AUTHENTICATION, unit.getKey(), SecurityContext.line(call),
                            Findings.snippet(call),
                            "Restringir permitAll() a rutas públicas concretas y exigir authenticated() para el resto.",
                            context.componentIdAt(call)));
                }
            }
        }
        return findings;
    }

    private boolean permitsEverything(MethodCallExpr permitAll) {
        Optional<MethodCallExpr> matcher = permitAll.getScope()
                .filter(MethodCallExpr.class::isInstance)
                .map(MethodCallExpr.class::cast);
        if (matcher.isEmpty()) {
            return false;
        }
        if (matcher.get().getNameAsString().equals("anyRequest")) {
            return true;
        }
        return MATCHER_METHODS.contains(matcher.get().getNameAsString())
                && matcher.get().getArguments().stream()
                .anyMatch(a -> a instanceof StringLiteralExpr s && s.getValue().equals("/**"));
    }
}
