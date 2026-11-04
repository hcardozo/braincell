package com.braincell.model.security;

import java.util.Map;

public record SecuritySummary(
        int totalFindings,
        Map<Severity, Integer> bySeverity,
        Map<SecurityCategory, Integer> byCategory
) {}
