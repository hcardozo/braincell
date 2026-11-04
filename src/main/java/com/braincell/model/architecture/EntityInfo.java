package com.braincell.model.architecture;

import java.util.List;

/**
 * @param table   explicit @Table name, or the Spring Boot default (snake_case of the class name)
 * @param fields  own and inherited (from @MappedSuperclass) persistent fields
 */
public record EntityInfo(
        String componentId,
        String name,
        ComponentKind kind,
        String table,
        String superclassId,
        String idField,
        String idType,
        List<EntityField> fields,
        List<EntityAssociation> associations
) {}
