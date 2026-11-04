package com.braincell.model.architecture;

import java.util.List;

/**
 * @param id        "com.x.OrderService#findById(Long)"
 * @param inherited true for Spring Data methods such as save or findById that the repository does not declare
 * @param calls     methods of project components this method calls
 * @param calledBy  methods of project components that call this one
 */
public record MethodInfo(
        String id,
        String name,
        String signature,
        int line,
        boolean inherited,
        List<CallRef> calls,
        List<CallRef> calledBy
) {}
