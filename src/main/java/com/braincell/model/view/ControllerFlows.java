package com.braincell.model.view;

import java.util.List;

public record ControllerFlows(
        String controllerId,
        String controllerName,
        List<EndpointFlow> endpoints
) {}
