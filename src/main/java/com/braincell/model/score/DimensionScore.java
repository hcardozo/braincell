package com.braincell.model.score;

import java.util.List;

/**
 * @param score     0–100, or null when the dimension could not be evaluated
 * @param weight    effective weight in the total: the Tabla 12 weight, redistributed when a dimension is missing
 * @param note      why it was not evaluated, or a caveat about partial data
 */
public record DimensionScore(
        ScoreDimension dimension,
        String label,
        Integer score,
        double weight,
        String note,
        List<ScoreDeduction> deductions
) {}
