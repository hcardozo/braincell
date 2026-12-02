package com.braincell.service.score;

import com.braincell.model.*;
import com.braincell.model.quality.QualityDimension;
import com.braincell.model.quality.QualityFinding;
import com.braincell.model.quality.QualityReport;
import com.braincell.model.score.BrainCellScore;
import com.braincell.model.score.DimensionScore;
import com.braincell.model.score.ScoreDeduction;
import com.braincell.model.score.ScoreDimension;
import com.braincell.model.security.SecurityCategory;
import com.braincell.model.security.SecurityFinding;
import com.braincell.model.security.SecurityReport;
import com.braincell.model.security.Severity;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class ScoreCalculatorTest {

    private final ScoreCalculator calculator = new ScoreCalculator();

    @Test
    void cleanProjectScoresOneHundredWithTheWeightsOfTabla12() {
        BrainCellScore score = calculator.calculate(quality(), security(), dependencies(List.of()));

        assertThat(score.score()).isEqualTo(100);
        assertThat(score.grade()).isEqualTo("A");
        assertThat(score.label()).isEqualTo("Excelente");
        assertThat(score.topActions()).isEmpty();
        assertThat(score.dimensions()).extracting(DimensionScore::dimension, DimensionScore::score, DimensionScore::weight)
                .containsExactly(
                        tuple(ScoreDimension.ARCHITECTURE, 100, 30.0),
                        tuple(ScoreDimension.CODE_QUALITY, 100, 25.0),
                        tuple(ScoreDimension.SECURITY, 100, 20.0),
                        tuple(ScoreDimension.DEPENDENCIES, 100, 25.0));
    }

    @Test
    void subtractsPointsPerFindingAndWeighsTheDimensions() {
        List<QualityFinding> qualityFindings = new ArrayList<>(List.of(
                qualityFinding("QUA-06", Severity.HIGH, QualityDimension.ARCHITECTURE, "A.java", 3),
                qualityFinding("QUA-05", Severity.MEDIUM, QualityDimension.ARCHITECTURE, "B.java", 5),
                qualityFinding("QUA-05", Severity.MEDIUM, QualityDimension.ARCHITECTURE, "C.java", 7)));
        // 8 complex methods: 40 points, capped at 30
        IntStream.rangeClosed(1, 8).forEach(i ->
                qualityFindings.add(qualityFinding("QUA-03", Severity.MEDIUM, QualityDimension.CODE, "S.java", i * 10)));
        SecurityReport security = security(securityFinding("SEC-01", Severity.HIGH, "application.yml", 5));
        DependencySecurityReport dependencies = dependencies(List.of(
                dependency("jackson-databind", "2.9.0", "2.18.0", true, "2.9.10.8",
                        vulnerability("CRITICAL"), vulnerability("HIGH")),
                dependency("guava", "30.0", "33.0", true, null),
                dependency("commons-io", "2.11.0", "2.11.0", false, null)));

        BrainCellScore score = calculator.calculate(quality(qualityFindings.toArray(QualityFinding[]::new)),
                security, dependencies);

        assertThat(score.dimensions()).extracting(DimensionScore::score).containsExactly(80, 70, 90, 71);
        // 80*0.30 + 70*0.25 + 90*0.20 + 71*0.25 = 77.25
        assertThat(score.score()).isEqualTo(77);
        assertThat(score.grade()).isEqualTo("B");

        assertThat(dimension(score, ScoreDimension.CODE_QUALITY).deductions()).singleElement().satisfies(d -> {
            assertThat(d.ruleId()).isEqualTo("QUA-03");
            assertThat(d.findings()).isEqualTo(8);
            assertThat(d.points()).isEqualTo(30);
            assertThat(d.capped()).isTrue();
            assertThat(d.globalImpact()).isEqualTo(7.5);
            assertThat(d.references()).hasSize(ScoreDeduction.MAX_REFERENCES).first().isEqualTo("S.java:10");
        });
        assertThat(dimension(score, ScoreDimension.ARCHITECTURE).deductions())
                .extracting(ScoreDeduction::ruleId, ScoreDeduction::title, ScoreDeduction::points)
                .containsExactly(tuple("QUA-05", "Violación de capas", 10), tuple("QUA-06", "QUA-06 title", 10));
        assertThat(dimension(score, ScoreDimension.DEPENDENCIES).deductions())
                .extracting(ScoreDeduction::ruleId, ScoreDeduction::severity, ScoreDeduction::points, ScoreDeduction::capped)
                .containsExactly(tuple("DEP-01", "CRITICAL", 25, true), tuple("DEP-02", "LOW", 4, false));
        assertThat(dimension(score, ScoreDimension.DEPENDENCIES).deductions().getFirst().title())
                .isEqualTo("Vulnerabilidades conocidas en jackson-databind (actualizar a 2.9.10.8)");

        assertThat(score.topActions()).extracting(ScoreDeduction::ruleId)
                .startsWith("QUA-03", "DEP-01");
    }

    @Test
    void sharesTheWeightOfDimensionsThatCannotBeEvaluated() {
        BrainCellScore score = calculator.calculate(quality(),
                security(securityFinding("SEC-06", Severity.HIGH, "SecurityConfig.java", 12)), null);

        DimensionScore dependencies = dimension(score, ScoreDimension.DEPENDENCIES);
        assertThat(dependencies.score()).isNull();
        assertThat(dependencies.weight()).isZero();
        assertThat(dependencies.note()).startsWith("No evaluada");
        assertThat(score.dimensions()).extracting(DimensionScore::weight).containsExactly(40.0, 33.3, 26.7, 0.0);
        // 100*0.4 + 100*0.333 + 90*0.267 = 97.3
        assertThat(score.score()).isEqualTo(97);
    }

    @Test
    void ignoresInformativeFindingsAndExplainsPartialDependencyData() {
        DependencySecurityReport dependencies = new DependencySecurityReport(null,
                List.of(dependency("lib", "1.0", "1.0", false, null, vulnerability("MODERATE"))),
                List.of(new UnverifiableDependency("g:a", "${revision}", "pom.xml", "unresolved")),
                List.of("OSV.dev query failed"));

        BrainCellScore score = calculator.calculate(quality(),
                security(securityFinding("SEC-05", Severity.INFO, "application.yml", 1)), dependencies);

        assertThat(dimension(score, ScoreDimension.SECURITY).score()).isEqualTo(100);
        assertThat(dimension(score, ScoreDimension.SECURITY).deductions()).isEmpty();
        // a severity OSV does not classify counts as UNKNOWN (5 points)
        assertThat(dimension(score, ScoreDimension.DEPENDENCIES).deductions()).singleElement()
                .extracting(ScoreDeduction::severity, ScoreDeduction::points).containsExactly("UNKNOWN", 5);
        assertThat(dimension(score, ScoreDimension.DEPENDENCIES).note())
                .contains("Resultado parcial", "1 dependencias sin versión verificable");
    }

    @Test
    void dimensionsNeverGoBelowZero() {
        QualityFinding[] findings = IntStream.range(0, 10)
                .mapToObj(i -> qualityFinding("QUA-0" + (i % 8 + 1), Severity.CRITICAL, QualityDimension.ARCHITECTURE,
                        "X.java", i))
                .toArray(QualityFinding[]::new);
        BrainCellScore score = calculator.calculate(quality(findings), security(), dependencies(List.of()));
        assertThat(dimension(score, ScoreDimension.ARCHITECTURE).score()).isZero();
        assertThat(score.score()).isEqualTo(70);
    }

    @Test
    void gradesByRange() {
        assertThat(List.of(100, 90, 89, 75, 74, 60, 59, 40, 39, 0)).extracting(ScoreCalculator::grade)
                .containsExactly("A", "A", "B", "B", "C", "C", "D", "D", "E", "E");
    }

    // ---------------------------------------------------------------- builders

    private static DimensionScore dimension(BrainCellScore score, ScoreDimension dimension) {
        return score.dimensions().stream().filter(d -> d.dimension() == dimension).findFirst().orElseThrow();
    }

    private static QualityReport quality(QualityFinding... findings) {
        return new QualityReport(null, List.of(), List.of(), List.of(findings));
    }

    private static QualityFinding qualityFinding(String ruleId, Severity severity, QualityDimension dimension,
                                                 String file, int line) {
        return new QualityFinding(ruleId, ruleId + " title", severity, dimension, file, line, "evidence", "fix", null);
    }

    private static SecurityReport security(SecurityFinding... findings) {
        return new SecurityReport(null, List.of(findings));
    }

    private static SecurityFinding securityFinding(String ruleId, Severity severity, String file, int line) {
        return new SecurityFinding(ruleId, ruleId + " title", severity, SecurityCategory.CONFIGURATION, file, line,
                "evidence", "fix", null);
    }

    private static DependencySecurityReport dependencies(List<DependencyReport> reports) {
        return new DependencySecurityReport(null, reports, List.of(), List.of());
    }

    private static DependencyReport dependency(String artifactId, String version, String latest, boolean outdated,
                                               String recommended, VulnerabilityFinding... vulnerabilities) {
        return new DependencyReport("org.example", artifactId, version, "compile", List.of("pom.xml"), latest,
                outdated, recommended, List.of(vulnerabilities));
    }

    private static VulnerabilityFinding vulnerability(String severity) {
        return new VulnerabilityFinding("GHSA-" + severity, List.of(), severity, "summary", null, null);
    }
}
