package com.braincell.model.view;

/**
 * @param type FLYWAY_MIGRATION, LIQUIBASE_CHANGELOG or SCRIPT
 */
public record SqlFile(
        String path,
        String type
) {}
