package com.braincell.model.architecture;

import java.util.List;

/**
 * @param warnings limits hit during the analysis, e.g. endpoints declared in generated code
 */
public record ArchitectureModel(
        ArchitectureSummary summary,
        List<Component> components,
        List<Endpoint> endpoints,
        List<EntityInfo> entities,
        List<JpaRepositoryInfo> repositories,
        List<Relation> relations,
        List<SourceParseError> parseErrors,
        List<String> warnings
) {}
