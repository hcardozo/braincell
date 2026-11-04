package com.braincell.service.architecture;

import com.braincell.service.source.JavaSourceIndex;
import com.github.javaparser.ast.body.MethodDeclaration;

import java.util.stream.Collectors;

/**
 * Stable method ids: "com.x.OrderService#findById(Long)". Inherited Spring Data methods,
 * whose parameter types are unknown, use "com.x.OrderRepository#save(..)".
 */
public final class MethodIds {

    private MethodIds() {
    }

    public static String signature(MethodDeclaration method) {
        return method.getNameAsString() + "(" + method.getParameters().stream()
                .map(p -> simpleType(p.getType().asString()) + (p.isVarArgs() ? "..." : ""))
                .collect(Collectors.joining(", ")) + ")";
    }

    public static String of(String typeId, MethodDeclaration method) {
        return typeId + "#" + signature(method);
    }

    public static String inherited(String typeId, String methodName) {
        return typeId + "#" + methodName + "(..)";
    }

    static String simpleType(String type) {
        String erased = JavaSourceIndex.eraseGenerics(type);
        String simple = erased.substring(erased.lastIndexOf('.') + 1);
        return type.endsWith("[]") ? simple + "[]" : simple;
    }
}
