package com.braincell.model.architecture;

/**
 * @param type           ONE_TO_ONE, ONE_TO_MANY, MANY_TO_ONE or MANY_TO_MANY
 * @param targetEntityId resolved project entity, or null when the target is not a project type
 * @param owningSide     false when mappedBy is declared
 */
public record EntityAssociation(
        String field,
        String type,
        String targetType,
        String targetEntityId,
        String mappedBy,
        boolean owningSide
) {}
