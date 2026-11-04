package com.braincell.model.security;

/**
 * @param evidence    offending code or configuration; secrets are always masked
 * @param componentId component containing the finding, when it is in Java code
 */
public record SecurityFinding(
        String ruleId,
        String title,
        Severity severity,
        SecurityCategory category,
        String file,
        int line,
        String evidence,
        String recommendation,
        String componentId
) {}
