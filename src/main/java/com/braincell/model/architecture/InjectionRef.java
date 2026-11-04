package com.braincell.model.architecture;

/**
 * @param componentId  the other side of the injection (target in dependsOn, source in usedBy)
 * @param declaredType type as declared at the injection point, e.g. an interface resolved to its implementation
 * @param via          CONSTRUCTOR, FIELD, SETTER or LOMBOK_CONSTRUCTOR
 * @param name         field or parameter name
 */
public record InjectionRef(
        String componentId,
        String declaredType,
        String via,
        String name
) {}
