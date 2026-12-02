package com.braincell.model.quality;

import java.util.List;

/**
 * @param hotspots types that most need attention (largest and most complex), at most {@code HOTSPOT_LIMIT}
 * @param cycles   groups of components that depend on each other through injection, as component ids
 */
public record QualityReport(
        QualitySummary summary,
        List<ClassMetrics> hotspots,
        List<List<String>> cycles,
        List<QualityFinding> findings
) {
    public static final int HOTSPOT_LIMIT = 10;
}
