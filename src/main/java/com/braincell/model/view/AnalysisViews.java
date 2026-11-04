package com.braincell.model.view;

import java.util.List;

/**
 * Ready-made groupings of the analysis, one per UI section.
 *
 * @param dependencies null when the project is not a Maven project
 */
public record AnalysisViews(
        List<ControllerFlows> endpointFlows,
        DataLayerView dataLayer,
        DependenciesView dependencies
) {}
