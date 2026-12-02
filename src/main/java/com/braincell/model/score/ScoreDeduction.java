package com.braincell.model.score;

import java.util.List;

/**
 * Points a rule takes from its dimension. Every lost point maps to concrete findings.
 *
 * @param ruleId       QUA-xx, SEC-xx, DEP-01 (known vulnerabilities) or DEP-02 (outdated versions)
 * @param severity     highest severity among its findings
 * @param findings     number of findings behind the deduction
 * @param points       points taken from the dimension (0–100 scale), after the cap
 * @param capped       true when the rule reached its cap, so more findings of the same kind no longer subtract
 * @param globalImpact points of the total score recovered by fixing every finding of this rule
 * @param references   where to look: "file:line" or Maven coordinates, at most {@code MAX_REFERENCES}
 */
public record ScoreDeduction(
        ScoreDimension dimension,
        String ruleId,
        String title,
        String severity,
        int findings,
        int points,
        boolean capped,
        double globalImpact,
        List<String> references
) {
    public static final int MAX_REFERENCES = 5;
}
