package com.braincell.model.view;

import com.braincell.model.architecture.ComponentKind;

import java.util.List;

/**
 * @param entities        entities managed by the repository, for repository nodes
 * @param implementations candidate implementations when the call goes to an interface with several
 *                        of them (Spring picks one at runtime, e.g. by profile)
 * @param cycle           the method already appears higher in this branch; children are not expanded
 * @param truncated       the maximum depth was reached
 */
public record FlowNode(
        String methodId,
        String componentId,
        ComponentKind componentKind,
        String method,
        int line,
        boolean inherited,
        List<String> entities,
        List<String> implementations,
        boolean cycle,
        boolean truncated,
        List<FlowNode> calls
) {}
