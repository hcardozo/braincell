package com.braincell.model.quality;

/**
 * Metrics of one top-level type.
 *
 * @param linesOfCode      lines with code, without blank lines or comments
 * @param maxComplexity    highest cyclomatic complexity among its methods and constructors
 * @param dependencies     injected dependencies (project components and external beans); 0 if it is not a component
 * @param dependents       components it is injected into
 */
public record ClassMetrics(
        String id,
        String file,
        int line,
        int linesOfCode,
        int methods,
        int maxComplexity,
        double averageComplexity,
        int dependencies,
        int dependents
) {}
