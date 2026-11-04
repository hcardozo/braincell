package com.braincell.model.view;

import com.braincell.model.DependencySecurityReport;
import com.braincell.model.MavenModule;

import java.util.List;

public record DependenciesView(
        List<MavenModule> modules,
        DependencySecurityReport security
) {}
