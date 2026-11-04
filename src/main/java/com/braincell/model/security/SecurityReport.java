package com.braincell.model.security;

import java.util.List;

public record SecurityReport(
        SecuritySummary summary,
        List<SecurityFinding> findings
) {}
