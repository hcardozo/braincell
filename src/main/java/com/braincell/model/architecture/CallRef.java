package com.braincell.model.architecture;

/**
 * @param methodId    the other side of the call (callee in calls, caller in calledBy)
 * @param line        line of the call in the caller
 * @param ambiguous   true when several overloads with the same number of arguments matched
 */
public record CallRef(
        String methodId,
        String componentId,
        int line,
        boolean ambiguous
) {}
