package com.braincell.model.quality;

import com.braincell.model.security.Severity;

import java.util.Map;

/**
 * @param linesOfCode             lines with code in the analyzed types, without blank lines or comments
 * @param averageMethodComplexity mean cyclomatic complexity of methods and constructors
 * @param complexMethods          methods above the complexity threshold
 * @param duplicatedBlocks        groups of methods with identical bodies
 */
public record QualitySummary(
        int classes,
        int methods,
        int linesOfCode,
        double averageMethodComplexity,
        int maxMethodComplexity,
        int complexMethods,
        int duplicatedBlocks,
        int circularDependencies,
        int totalFindings,
        Map<Severity, Integer> bySeverity,
        Map<QualityDimension, Integer> byDimension,
        Map<String, Integer> byRule
) {}
