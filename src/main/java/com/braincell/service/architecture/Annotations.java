package com.braincell.service.architecture;

import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.ast.nodeTypes.NodeWithAnnotations;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Helpers to read annotations by simple name, whether they are written imported or fully qualified.
 */
public final class Annotations {

    private Annotations() {
    }

    public static String simpleName(AnnotationExpr annotation) {
        String name = annotation.getNameAsString();
        return name.substring(name.lastIndexOf('.') + 1);
    }

    public static List<String> simpleNames(NodeWithAnnotations<?> node) {
        return node.getAnnotations().stream().map(Annotations::simpleName).toList();
    }

    public static Optional<AnnotationExpr> find(NodeWithAnnotations<?> node, Set<String> simpleNames) {
        return node.getAnnotations().stream().filter(a -> simpleNames.contains(simpleName(a))).findFirst();
    }

    public static Optional<AnnotationExpr> find(NodeWithAnnotations<?> node, String simpleName) {
        return find(node, Set.of(simpleName));
    }

    public static boolean has(NodeWithAnnotations<?> node, String simpleName) {
        return find(node, simpleName).isPresent();
    }

    /**
     * Value of the first attribute present among {@code names}; "value" also matches the single-member form.
     */
    public static Optional<Expression> attribute(AnnotationExpr annotation, String... names) {
        if (annotation instanceof SingleMemberAnnotationExpr single) {
            for (String name : names) {
                if (name.equals("value")) {
                    return Optional.of(single.getMemberValue());
                }
            }
            return Optional.empty();
        }
        if (annotation instanceof NormalAnnotationExpr normal) {
            for (String name : names) {
                for (MemberValuePair pair : normal.getPairs()) {
                    if (pair.getNameAsString().equals(name)) {
                        return Optional.of(pair.getValue());
                    }
                }
            }
        }
        return Optional.empty();
    }

    public static Optional<String> stringAttribute(AnnotationExpr annotation, String... names) {
        return attribute(annotation, names).flatMap(e -> strings(e, null).stream().findFirst());
    }

    public static boolean booleanAttribute(AnnotationExpr annotation, String name) {
        return attribute(annotation, name)
                .map(e -> e instanceof BooleanLiteralExpr b ? b.getValue() : "true".equals(e.toString()))
                .orElse(false);
    }

    /**
     * String values of an annotation member: literals, text blocks, arrays, concatenations and
     * {@code static final String} constants declared in {@code owner}. Unknown constants are kept as "{NAME}".
     */
    public static List<String> strings(Expression expression, TypeDeclaration<?> owner) {
        List<String> values = new ArrayList<>();
        if (expression instanceof StringLiteralExpr literal) {
            values.add(literal.getValue());
        } else if (expression instanceof TextBlockLiteralExpr textBlock) {
            values.add(textBlock.stripIndent());
        } else if (expression instanceof ArrayInitializerExpr array) {
            array.getValues().forEach(value -> values.addAll(strings(value, owner)));
        } else if (expression instanceof BinaryExpr binary && binary.getOperator() == BinaryExpr.Operator.PLUS) {
            List<String> left = strings(binary.getLeft(), owner);
            List<String> right = strings(binary.getRight(), owner);
            values.add((left.isEmpty() ? "" : left.getFirst()) + (right.isEmpty() ? "" : right.getFirst()));
        } else if (expression instanceof NameExpr || expression instanceof FieldAccessExpr) {
            String name = expression instanceof NameExpr n ? n.getNameAsString()
                    : ((FieldAccessExpr) expression).getNameAsString();
            values.add(constant(owner, name).orElse("{" + name + "}"));
        } else if (expression != null) {
            values.add(expression.toString());
        }
        return values;
    }

    private static Optional<String> constant(TypeDeclaration<?> owner, String name) {
        if (owner == null) {
            return Optional.empty();
        }
        for (BodyDeclaration<?> member : owner.getMembers()) {
            if (member instanceof FieldDeclaration field) {
                for (VariableDeclarator variable : field.getVariables()) {
                    if (variable.getNameAsString().equals(name)
                            && variable.getInitializer().orElse(null) instanceof StringLiteralExpr literal) {
                        return Optional.of(literal.getValue());
                    }
                }
            }
        }
        return Optional.empty();
    }
}
