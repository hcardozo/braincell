package com.braincell.service.security.rules;

import com.braincell.model.security.SecurityCategory;
import com.braincell.model.security.SecurityFinding;
import com.braincell.model.security.Severity;
import com.braincell.service.security.Findings;
import com.braincell.service.security.SecurityContext;
import com.braincell.service.security.SecurityRule;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.*;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Pattern;

/**
 * SEC-02: SQL/JPQL built by concatenating or formatting strings (SQL injection).
 * Follows one level of local variables: {@code String sql = "..." + x; jdbc.query(sql)}.
 */
@Component
public class SqlConcatenationRule implements SecurityRule {

    static final String ID = "SEC-02";

    // Methods that always receive a query as first argument
    private static final Set<String> QUERY_METHODS = Set.of(
            "createQuery", "createNativeQuery", "prepareStatement", "prepareCall", "executeQuery",
            "executeUpdate", "executeLargeUpdate", "addBatch", "sql", "nativeQuery");

    // Generic names: only reported when the string looks like SQL
    private static final Set<String> MAYBE_QUERY_METHODS = Set.of(
            "query", "queryForObject", "queryForList", "queryForMap", "queryForRowSet", "queryForStream",
            "update", "batchUpdate", "execute");

    private static final Pattern SQL = Pattern.compile(
            "(?i)\\b(select|insert|update|delete|from|where|order\\s+by|values|into|join)\\b");
    private static final Pattern CONSTANT = Pattern.compile("^[A-Z][A-Z0-9_]*$");

    @Override
    public List<SecurityFinding> evaluate(SecurityContext context) {
        List<SecurityFinding> findings = new ArrayList<>();
        for (Map.Entry<String, CompilationUnit> unit : context.sources().units().entrySet()) {
            for (MethodCallExpr call : unit.getValue().findAll(MethodCallExpr.class)) {
                String name = call.getNameAsString();
                boolean always = QUERY_METHODS.contains(name);
                if ((!always && !MAYBE_QUERY_METHODS.contains(name)) || call.getArguments().isEmpty()) {
                    continue;
                }
                Optional<Expression> dynamic = dynamicString(call.getArgument(0), call, true);
                if (dynamic.isEmpty()) {
                    continue;
                }
                // with sql += x the SQL keywords live in the variable declaration, not in the concatenation
                String text = literalText(dynamic.get()) + variableLiterals(call.getArgument(0), call);
                if (!always && !SQL.matcher(text).find()) {
                    continue;
                }
                findings.add(new SecurityFinding(ID, "Consulta SQL construida concatenando texto", Severity.HIGH,
                        SecurityCategory.INJECTION, unit.getKey(), SecurityContext.line(call),
                        name + "(" + Findings.snippet(dynamic.get()) + ")",
                        "Usar parámetros enlazados (?, :nombre, setParameter) o la API de Criteria en lugar de"
                                + " concatenar valores en la consulta.",
                        context.componentIdAt(call)));
            }
        }
        return findings;
    }

    private Optional<Expression> dynamicString(Expression expression, Node site, boolean followVariables) {
        if (expression instanceof EnclosedExpr enclosed) {
            return dynamicString(enclosed.getInner(), site, followVariables);
        }
        if (expression instanceof BinaryExpr binary && binary.getOperator() == BinaryExpr.Operator.PLUS) {
            return hasNonConstantOperand(binary) ? Optional.of(binary) : Optional.empty();
        }
        if (expression instanceof MethodCallExpr call) {
            String name = call.getNameAsString();
            boolean stringFormat = name.equals("format") && call.getScope().map(s -> s.toString().equals("String")).orElse(false)
                    && call.getArguments().size() > 1;
            boolean formatted = name.equals("formatted") && !call.getArguments().isEmpty();
            boolean concat = name.equals("concat") && !call.getArguments().isEmpty();
            return stringFormat || formatted || concat ? Optional.of(call) : Optional.empty();
        }
        if (expression instanceof NameExpr variable && followVariables) {
            Optional<CallableDeclaration> callable = site.findAncestor(CallableDeclaration.class);
            if (callable.isEmpty()) {
                return Optional.empty();
            }
            String name = variable.getNameAsString();
            for (VariableDeclarator declarator : callable.get().findAll(VariableDeclarator.class)) {
                if (declarator.getNameAsString().equals(name) && declarator.getInitializer().isPresent()) {
                    Optional<Expression> dynamic = dynamicString(declarator.getInitializer().get(), site, false);
                    if (dynamic.isPresent()) {
                        return dynamic;
                    }
                }
            }
            for (AssignExpr assign : callable.get().findAll(AssignExpr.class)) {
                if (assign.getTarget().toString().equals(name)) {
                    if (assign.getOperator() == AssignExpr.Operator.PLUS && !isConstant(assign.getValue())) {
                        return Optional.of(assign);
                    }
                    Optional<Expression> dynamic = dynamicString(assign.getValue(), site, false);
                    if (dynamic.isPresent()) {
                        return dynamic;
                    }
                }
            }
        }
        return Optional.empty();
    }

    private boolean hasNonConstantOperand(BinaryExpr binary) {
        Deque<Expression> pending = new ArrayDeque<>(List.of(binary.getLeft(), binary.getRight()));
        while (!pending.isEmpty()) {
            Expression operand = pending.pop();
            if (operand instanceof BinaryExpr nested && nested.getOperator() == BinaryExpr.Operator.PLUS) {
                pending.push(nested.getLeft());
                pending.push(nested.getRight());
            } else if (operand instanceof EnclosedExpr enclosed) {
                pending.push(enclosed.getInner());
            } else if (!isConstant(operand)) {
                return true;
            }
        }
        return false;
    }

    private boolean isConstant(Expression expression) {
        if (expression instanceof LiteralExpr) {
            return true;
        }
        if (expression instanceof NameExpr name) {
            return CONSTANT.matcher(name.getNameAsString()).matches();
        }
        if (expression instanceof FieldAccessExpr field) {
            return CONSTANT.matcher(field.getNameAsString()).matches();
        }
        return false;
    }

    private String variableLiterals(Expression argument, Node site) {
        if (!(argument instanceof NameExpr variable)) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        site.findAncestor(CallableDeclaration.class).ifPresent(callable -> {
            for (VariableDeclarator declarator : callable.findAll(VariableDeclarator.class)) {
                if (declarator.getNameAsString().equals(variable.getNameAsString())) {
                    declarator.getInitializer().ifPresent(init -> text.append(literalText(init)));
                }
            }
        });
        return text.toString();
    }

    private String literalText(Expression expression) {
        StringBuilder text = new StringBuilder();
        expression.findAll(StringLiteralExpr.class).forEach(s -> text.append(s.getValue()).append(' '));
        expression.findAll(TextBlockLiteralExpr.class).forEach(s -> text.append(s.getValue()).append(' '));
        return text.toString();
    }
}
