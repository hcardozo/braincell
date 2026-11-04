package com.braincell.model.architecture;

/**
 * @param nullable    false when @Column(nullable = false) is present, null when not declared
 * @param declaredIn  id of the class declaring the field (differs for inherited fields)
 */
public record EntityField(
        String name,
        String type,
        String column,
        boolean id,
        Boolean nullable,
        String declaredIn
) {}
