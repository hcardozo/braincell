package com.braincell.model.score;

import java.util.List;

/**
 * Overall technical health of the project, from 0 to 100, computed with explicit rules.
 *
 * @param grade       A (90–100), B (75–89), C (60–74), D (40–59) or E (0–39)
 * @param label       grade in words, e.g. "Bueno"
 * @param topActions  deductions with the highest impact on the total: what to fix first
 */
public record BrainCellScore(
        int score,
        String grade,
        String label,
        List<DimensionScore> dimensions,
        List<ScoreDeduction> topActions
) {
    public static final int TOP_ACTIONS = 5;
}
