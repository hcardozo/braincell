package com.braincell.model.view;

import com.braincell.model.architecture.EntityInfo;
import com.braincell.model.architecture.JpaRepositoryInfo;

import java.util.List;

/**
 * Everything related to the database, for the DBA section.
 *
 * @param jdbcDrivers driver dependencies found in the pom files, e.g. "org.postgresql:postgresql:42.7.11"
 */
public record DataLayerView(
        List<EntityInfo> entities,
        List<JpaRepositoryInfo> repositories,
        List<EntityUsage> entityUsage,
        List<DatasourceConfig> datasources,
        List<SqlFile> sqlFiles,
        List<String> jdbcDrivers
) {}
