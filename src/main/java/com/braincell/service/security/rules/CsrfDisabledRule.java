package com.braincell.service.security.rules;

import com.braincell.model.security.SecurityCategory;
import com.braincell.model.security.SecurityFinding;
import com.braincell.model.security.Severity;
import com.braincell.service.security.Findings;
import com.braincell.service.security.SecurityContext;
import com.braincell.service.security.SecurityRule;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.expr.*;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * SEC-03: CSRF protection disabled, in its three common spellings:
 * {@code csrf().disable()}, {@code csrf(AbstractHttpConfigurer::disable)} and {@code csrf(c -> c.disable())}.
 */
@Component
public class CsrfDisabledRule implements SecurityRule {

    static final String ID = "SEC-03";

    @Override
    public List<SecurityFinding> evaluate(SecurityContext context) {
        List<SecurityFinding> findings = new ArrayList<>();
        for (Map.Entry<String, CompilationUnit> unit : context.sources().units().entrySet()) {
            // stateless APIs authenticated with tokens are not exposed to CSRF
            boolean stateless = unit.getValue().findAll(SimpleName.class).stream()
                    .anyMatch(n -> n.getIdentifier().equals("STATELESS"));
            for (MethodCallExpr call : unit.getValue().findAll(MethodCallExpr.class)) {
                if (!disablesCsrf(call)) {
                    continue;
                }
                findings.add(new SecurityFinding(ID, "Protección CSRF deshabilitada",
                        stateless ? Severity.LOW : Severity.MEDIUM, SecurityCategory.WEB, unit.getKey(),
                        SecurityContext.line(call), Findings.snippet(call),
                        stateless
                                ? "Aceptable en una API sin sesión (STATELESS) autenticada con tokens; verificar que no"
                                + " se usen cookies de sesión."
                                : "Mantener CSRF habilitado en aplicaciones con sesión o cookies; deshabilitarlo solo"
                                + " para APIs sin estado.",
                        context.componentIdAt(call)));
            }
        }
        return findings;
    }

    private boolean disablesCsrf(MethodCallExpr call) {
        if (call.getNameAsString().equals("disable")) {
            return call.getScope().filter(s -> s instanceof MethodCallExpr m && m.getNameAsString().equals("csrf")).isPresent();
        }
        if (!call.getNameAsString().equals("csrf") || call.getArguments().isEmpty()) {
            return false;
        }
        Expression argument = call.getArgument(0);
        if (argument instanceof MethodReferenceExpr reference) {
            return reference.getIdentifier().equals("disable");
        }
        if (argument instanceof LambdaExpr lambda) {
            return lambda.getBody().findAll(MethodCallExpr.class).stream()
                    .anyMatch(m -> m.getNameAsString().equals("disable"));
        }
        return false;
    }
}
