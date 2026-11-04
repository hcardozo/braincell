package com.braincell.model.view;

import java.util.List;

/**
 * @param components every component reached from the endpoint, in call order
 * @param entities   entities reached through repositories
 * @param flow       call tree starting at the handler method
 */
public record EndpointFlow(
        String endpointId,
        String httpMethod,
        String path,
        List<String> components,
        List<String> entities,
        FlowNode flow
) {}
