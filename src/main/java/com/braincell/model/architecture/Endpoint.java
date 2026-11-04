package com.braincell.model.architecture;

import java.util.List;

/**
 * @param id                  "GET /api/orders/{id}"
 * @param httpMethod          GET, POST, ... or ANY when the mapping does not restrict it
 * @param source              ANNOTATION (on the controller), INTERFACE (inherited from a project interface)
 *                            or OPENAPI (from the spec, for controllers implementing generated interfaces)
 * @param securityAnnotations e.g. "@PreAuthorize(hasRole('ADMIN'))"
 */
public record Endpoint(
        String id,
        String httpMethod,
        String path,
        String controllerId,
        String handlerMethodId,
        int line,
        String source,
        List<EndpointParameter> parameters,
        String returnType,
        List<String> securityAnnotations
) {}
