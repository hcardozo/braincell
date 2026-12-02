package com.braincell.service.score;

import com.braincell.model.DependencyReport;
import com.braincell.model.DependencySecurityReport;
import com.braincell.model.VulnerabilityFinding;
import com.braincell.model.quality.QualityDimension;
import com.braincell.model.quality.QualityFinding;
import com.braincell.model.quality.QualityReport;
import com.braincell.model.score.*;
import com.braincell.model.security.SecurityFinding;
import com.braincell.model.security.SecurityReport;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * BrainCell Score: each dimension starts at 100 and loses points per finding according to its severity.
 * Findings of the same rule add up to a cap, so one repeated problem cannot hide all the others and large
 * projects are not punished just for their size. The total is the weighted mean of Tabla 12; when a dimension
 * cannot be evaluated (e.g. no pom.xml) its weight is shared among the others in proportion.
 */
@Service
public class ScoreCalculator {

    /** Points per finding, by severity. UNKNOWN is a vulnerability whose severity OSV does not publish. */
    static final Map<String, Integer> POINTS = Map.of(
            "CRITICAL", 20, "HIGH", 10, "MEDIUM", 5, "UNKNOWN", 5, "LOW", 2, "INFO", 0);

    private static final List<String> SEVERITY_ORDER = List.of("CRITICAL", "HIGH", "MEDIUM", "UNKNOWN", "LOW", "INFO");

    /** Highest number of points a single rule can take from its dimension. */
    static final int ARCHITECTURE_RULE_CAP = 30;
    static final int CODE_RULE_CAP = 30;
    static final int SECURITY_RULE_CAP = 40;
    /** Vulnerabilities are capped per dependency: upgrading it removes them all at once. */
    static final int VULNERABLE_DEPENDENCY_CAP = 25;
    static final int OUTDATED_POINTS = 2;
    static final int OUTDATED_CAP = 20;

    /** Deduction before weights are known. */
    private static final class Draft {
        final ScoreDimension dimension;
        final String ruleId;
        final String title;
        final int cap;
        String severity = "INFO";
        int findings;
        int rawPoints;
        final List<String> references = new ArrayList<>();

        Draft(ScoreDimension dimension, String ruleId, String title, int cap) {
            this.dimension = dimension;
            this.ruleId = ruleId;
            this.title = title;
            this.cap = cap;
        }

        void add(String findingSeverity, int points, String reference) {
            findings++;
            rawPoints += points;
            if (SEVERITY_ORDER.indexOf(findingSeverity) < SEVERITY_ORDER.indexOf(severity)) {
                severity = findingSeverity;
            }
            if (reference != null && references.size() < ScoreDeduction.MAX_REFERENCES
                    && !references.contains(reference)) {
                references.add(reference);
            }
        }

        int points() {
            return Math.min(rawPoints, cap);
        }
    }

    public BrainCellScore calculate(QualityReport quality, SecurityReport security,
                                    DependencySecurityReport dependencies) {
        Map<ScoreDimension, List<Draft>> drafts = new EnumMap<>(ScoreDimension.class);
        Map<ScoreDimension, String> notes = new EnumMap<>(ScoreDimension.class);

        if (quality != null) {
            drafts.put(ScoreDimension.ARCHITECTURE, fromQuality(quality, QualityDimension.ARCHITECTURE,
                    ScoreDimension.ARCHITECTURE, ARCHITECTURE_RULE_CAP));
            drafts.put(ScoreDimension.CODE_QUALITY, fromQuality(quality, QualityDimension.CODE,
                    ScoreDimension.CODE_QUALITY, CODE_RULE_CAP));
        }
        if (security != null) {
            drafts.put(ScoreDimension.SECURITY, fromSecurity(security));
        }
        if (dependencies != null) {
            drafts.put(ScoreDimension.DEPENDENCIES, fromDependencies(dependencies));
            dependencyNote(dependencies).ifPresent(n -> notes.put(ScoreDimension.DEPENDENCIES, n));
        } else {
            notes.put(ScoreDimension.DEPENDENCIES,
                    "No evaluada: no hay pom.xml analizable (por ejemplo, un proyecto Gradle). Su peso se reparte "
                            + "entre las demás dimensiones.");
        }

        int evaluatedWeight = drafts.keySet().stream().mapToInt(ScoreDimension::weight).sum();
        List<DimensionScore> dimensions = new ArrayList<>();
        List<ScoreDeduction> all = new ArrayList<>();
        double total = 0;
        for (ScoreDimension dimension : ScoreDimension.values()) {
            List<Draft> dimensionDrafts = drafts.get(dimension);
            if (dimensionDrafts == null) {
                dimensions.add(new DimensionScore(dimension, dimension.label(), null, 0,
                        notes.getOrDefault(dimension, "No evaluada"), List.of()));
                continue;
            }
            double weight = round(100.0 * dimension.weight() / evaluatedWeight);
            List<ScoreDeduction> deductions = dimensionDrafts.stream()
                    .filter(d -> d.points() > 0)
                    .map(d -> new ScoreDeduction(dimension, d.ruleId, d.title, d.severity, d.findings, d.points(),
                            d.rawPoints > d.cap, round(d.points() * weight / 100), List.copyOf(d.references)))
                    .sorted(Comparator.comparingInt(ScoreDeduction::points).reversed()
                            .thenComparing(ScoreDeduction::ruleId))
                    .toList();
            int score = Math.max(0, 100 - deductions.stream().mapToInt(ScoreDeduction::points).sum());
            total += score * weight / 100;
            all.addAll(deductions);
            dimensions.add(new DimensionScore(dimension, dimension.label(), score, weight,
                    notes.get(dimension), deductions));
        }

        int score = evaluatedWeight == 0 ? 0 : (int) Math.round(total);
        List<ScoreDeduction> topActions = all.stream()
                .sorted(Comparator.comparingDouble(ScoreDeduction::globalImpact).reversed()
                        .thenComparing(ScoreDeduction::ruleId))
                .limit(BrainCellScore.TOP_ACTIONS)
                .toList();
        return new BrainCellScore(score, grade(score), label(score), dimensions, topActions);
    }

    // ---------------------------------------------------------------- sources

    private static List<Draft> fromQuality(QualityReport report, QualityDimension source, ScoreDimension target,
                                           int cap) {
        Map<String, Draft> byRule = new LinkedHashMap<>();
        for (QualityFinding f : report.findings()) {
            if (f.dimension() == source) {
                byRule.computeIfAbsent(f.ruleId(), id -> new Draft(target, id, ruleTitle(f.ruleId(), f.title()), cap))
                        .add(f.severity().name(), POINTS.get(f.severity().name()), location(f.file(), f.line()));
            }
        }
        return new ArrayList<>(byRule.values());
    }

    private static List<Draft> fromSecurity(SecurityReport report) {
        Map<String, Draft> byRule = new LinkedHashMap<>();
        for (SecurityFinding f : report.findings()) {
            byRule.computeIfAbsent(f.ruleId(), id -> new Draft(ScoreDimension.SECURITY, id, f.title(),
                            SECURITY_RULE_CAP))
                    .add(f.severity().name(), POINTS.get(f.severity().name()), location(f.file(), f.line()));
        }
        return new ArrayList<>(byRule.values());
    }

    private static List<Draft> fromDependencies(DependencySecurityReport report) {
        List<Draft> drafts = new ArrayList<>();
        Draft outdated = new Draft(ScoreDimension.DEPENDENCIES, "DEP-02", "Dependencias desactualizadas",
                OUTDATED_CAP);
        for (DependencyReport dependency : report.dependencies()) {
            String coordinates = dependency.groupId() + ":" + dependency.artifactId() + ":" + dependency.version();
            if (!dependency.vulnerabilities().isEmpty()) {
                Draft vulnerable = new Draft(ScoreDimension.DEPENDENCIES, "DEP-01",
                        "Vulnerabilidades conocidas en " + dependency.artifactId()
                                + (dependency.recommendedVersion() == null ? ""
                                : " (actualizar a " + dependency.recommendedVersion() + ")"),
                        VULNERABLE_DEPENDENCY_CAP);
                for (VulnerabilityFinding v : dependency.vulnerabilities()) {
                    String severity = POINTS.containsKey(v.severity()) ? v.severity() : "UNKNOWN";
                    vulnerable.add(severity, POINTS.get(severity), coordinates);
                }
                drafts.add(vulnerable);
            }
            if (dependency.outdated()) {
                outdated.add("LOW", OUTDATED_POINTS, coordinates + " → " + dependency.latestVersion());
            }
        }
        drafts.add(outdated);
        return drafts;
    }

    private static Optional<String> dependencyNote(DependencySecurityReport report) {
        List<String> parts = new ArrayList<>();
        if (!report.warnings().isEmpty()) {
            parts.add("Resultado parcial: no se pudo consultar todo en OSV.dev o Maven Central");
        }
        if (!report.unverifiable().isEmpty()) {
            parts.add(report.unverifiable().size() + " dependencias sin versión verificable no restan puntos");
        }
        return parts.isEmpty() ? Optional.empty() : Optional.of(String.join(". ", parts) + ".");
    }

    // ---------------------------------------------------------------- helpers

    /** Layer violations have several titles; the deduction uses one for the whole rule. */
    private static String ruleTitle(String ruleId, String findingTitle) {
        return "QUA-05".equals(ruleId) ? "Violación de capas" : findingTitle;
    }

    private static String location(String file, int line) {
        return file == null ? null : line > 0 ? file + ":" + line : file;
    }

    static String grade(int score) {
        return score >= 90 ? "A" : score >= 75 ? "B" : score >= 60 ? "C" : score >= 40 ? "D" : "E";
    }

    private static String label(int score) {
        return switch (grade(score)) {
            case "A" -> "Excelente";
            case "B" -> "Bueno";
            case "C" -> "Aceptable";
            case "D" -> "Deficiente";
            default -> "Crítico";
        };
    }

    private static double round(double value) {
        return Math.round(value * 10) / 10.0;
    }
}
