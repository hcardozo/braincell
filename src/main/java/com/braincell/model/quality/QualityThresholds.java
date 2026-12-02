package com.braincell.model.quality;

/**
 * Limits above which a metric becomes a finding. {@code warn} gives the lower severity, {@code high} the higher.
 */
public record QualityThresholds(
        int classLinesWarn, int classLinesHigh,
        int methodLinesWarn, int methodLinesHigh,
        int complexityWarn, int complexityHigh,
        int dependenciesWarn, int dependenciesHigh,
        int duplicateMinLines
) {
    public static QualityThresholds defaults() {
        return new QualityThresholds(500, 1000, 50, 100, 10, 20, 7, 12, 8);
    }
}
