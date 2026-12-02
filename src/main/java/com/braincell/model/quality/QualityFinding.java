package com.braincell.model.quality;

import com.braincell.model.security.Severity;

/**
 * @param evidence    measured value or offending element, e.g. "complejidad 23 (máximo 10)"
 * @param componentId component or type (FQN) containing the finding
 */
public record QualityFinding(
        String ruleId,
        String title,
        Severity severity,
        QualityDimension dimension,
        String file,
        int line,
        String evidence,
        String recommendation,
        String componentId
) {}
