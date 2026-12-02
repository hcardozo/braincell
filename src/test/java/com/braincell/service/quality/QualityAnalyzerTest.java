package com.braincell.service.quality;

import com.braincell.fixtures.ShopFixture;
import com.braincell.model.quality.*;
import com.braincell.model.security.Severity;
import com.braincell.service.architecture.ArchitectureAnalyzer;
import com.braincell.service.source.JavaSourceIndex;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class QualityAnalyzerTest {

    private static final String CONTROLLER = """
            package com.demo.web;

            import com.demo.repository.UserRepository;
            import com.demo.service.UserService;
            import org.springframework.beans.factory.annotation.Autowired;
            import org.springframework.web.bind.annotation.*;

            @RestController
            public class UserController {

                @Autowired
                private UserRepository userRepository;

                @Autowired
                private UserService userService;

                @GetMapping("/users/count")
                public long count() {
                    return userRepository.count();
                }
            }
            """;

    private static final String USER_SERVICE = """
            package com.demo.service;

            import org.springframework.stereotype.Service;

            @Service
            public class UserService {

                private final AuditService auditService;

                public UserService(AuditService auditService) {
                    this.auditService = auditService;
                }

                // decisions: if, &&, else-if, for, if, 3 case labels, ?:, catch = 10 -> complexity 11
                public String classify(int a, int b, int[] values) {
                    String result = "";
                    if (a > 0 && b > 0) {
                        result = "both";
                    } else if (a < 0) {
                        result = "negative";
                    }
                    for (int v : values) {
                        if (v == 0) {
                            result += "zero";
                        }
                    }
                    switch (a) {
                        case 1, 2 -> result += "small";
                        case 3 -> result += "three";
                        default -> result += "other";
                    }
                    result = result.isEmpty() ? "none" : result;
                    try {
                        Integer.parseInt(result);
                    } catch (NumberFormatException e) {
                        result = result.trim();
                    }
                    return result;
                }

                public int total(int[] values) {
                    int sum = 0;
                    int count = 0;
                    for (int v : values) {
                        sum += v;
                        count++;
                    }
                    int average = count == 0 ? 0 : sum / count;
                    System.out.println("sum=" + sum);
                    System.out.println("average=" + average);
                    return sum;
                }
            }
            """;

    private static final String AUDIT_SERVICE = """
            package com.demo.service;

            import com.demo.web.UserController;
            import org.springframework.stereotype.Service;

            @Service
            public class AuditService {

                private final UserService userService;
                private final UserController userController;

                public AuditService(UserService userService, UserController userController) {
                    this.userService = userService;
                    this.userController = userController;
                }

                /** Same body as UserService#total, formatted differently and with comments. */
                public int sumAll(int[] values) {
                    int sum = 0;   // running total
                    int count = 0;
                    for (int v : values) { sum += v; count++; }
                    int average = count == 0 ? 0 : sum / count;
                    System.out.println("sum=" + sum);
                    System.out.println("average=" + average);
                    return sum;
                }
            }
            """;

    private static final String REPOSITORY = """
            package com.demo.repository;

            import org.springframework.data.jpa.repository.JpaRepository;

            public interface UserRepository extends JpaRepository<User, Long> {
            }
            """;

    private static final String GENERATED = """
            package com.demo.api;

            @javax.annotation.processing.Generated("openapi-generator")
            public class GeneratedApi {
                public int huge(int a) {
                    return a > 1 && a > 2 && a > 3 && a > 4 && a > 5 && a > 6 && a > 7 && a > 8 && a > 9 && a > 10
                            && a > 11 ? 1 : 0;
                }
            }
            """;

    private static final QualityThresholds LIMITS = new QualityThresholds(40, 1000, 20, 100, 10, 20, 1, 12, 8);

    private static final QualityReport REPORT = analyze(LIMITS);

    private static QualityReport analyze(QualityThresholds limits) {
        JavaSourceIndex sources = JavaSourceIndex.fromSources(Map.of(
                "src/main/java/com/demo/web/UserController.java", CONTROLLER,
                "src/main/java/com/demo/service/UserService.java", USER_SERVICE,
                "src/main/java/com/demo/service/AuditService.java", AUDIT_SERVICE,
                "src/main/java/com/demo/repository/UserRepository.java", REPOSITORY,
                "src/main/java/com/demo/api/GeneratedApi.java", GENERATED));
        return new QualityAnalyzer(limits).analyze(sources, new ArchitectureAnalyzer().analyze(sources));
    }

    @Test
    void measuresCyclomaticComplexity() {
        assertThat(findings("QUA-03")).singleElement().satisfies(f -> {
            assertThat(f.severity()).isEqualTo(Severity.MEDIUM);
            assertThat(f.dimension()).isEqualTo(QualityDimension.CODE);
            assertThat(f.componentId()).isEqualTo("com.demo.service.UserService");
            assertThat(f.evidence()).isEqualTo("UserService#classify(int, int, int[]): complejidad 11 (máximo 10)");
        });
        assertThat(REPORT.summary().maxMethodComplexity()).isEqualTo(11);
        assertThat(REPORT.summary().complexMethods()).isEqualTo(1);
    }

    @Test
    void flagsLargeClassesAndMethods() {
        assertThat(findings("QUA-01")).extracting(QualityFinding::componentId)
                .containsExactly("com.demo.service.UserService");
        assertThat(findings("QUA-02")).extracting(QualityFinding::evidence)
                .singleElement().asString().startsWith("UserService#classify(int, int, int[]): ");
    }

    @Test
    void detectsDuplicatedMethodBodiesIgnoringFormattingAndComments() {
        assertThat(findings("QUA-08")).singleElement().satisfies(f -> {
            assertThat(f.severity()).isEqualTo(Severity.LOW);
            assertThat(f.evidence()).contains("AuditService#sumAll", "UserService#total");
        });
        assertThat(REPORT.summary().duplicatedBlocks()).isEqualTo(1);
    }

    @Test
    void detectsFieldInjection() {
        assertThat(findings("QUA-04")).extracting(QualityFinding::componentId, QualityFinding::evidence)
                .containsExactly(tuple("com.demo.web.UserController", "UserController: userRepository, userService"));
    }

    @Test
    void detectsLayerViolations() {
        assertThat(findings("QUA-05")).extracting(QualityFinding::title, QualityFinding::severity)
                .containsExactlyInAnyOrder(
                        tuple("Dependencia invertida: un componente depende de un controlador", Severity.HIGH),
                        tuple("Controlador accede directo a un repositorio", Severity.MEDIUM));
        assertThat(findings("QUA-05")).allMatch(f -> f.dimension() == QualityDimension.ARCHITECTURE);
    }

    @Test
    void detectsCircularDependenciesAsAPath() {
        // AuditService -> UserService -> AuditService, and AuditService -> UserController -> UserService
        assertThat(REPORT.cycles()).singleElement().satisfies(cycle ->
                assertThat(cycle).startsWith("com.demo.service.AuditService"));
        assertThat(findings("QUA-06")).singleElement().satisfies(f -> {
            assertThat(f.severity()).isEqualTo(Severity.HIGH);
            assertThat(f.evidence()).startsWith("AuditService → ").endsWith("→ AuditService");
        });
    }

    @Test
    void detectsHighCoupling() {
        assertThat(findings("QUA-07")).extracting(QualityFinding::componentId)
                .containsExactlyInAnyOrder("com.demo.web.UserController", "com.demo.service.AuditService");
    }

    @Test
    void skipsGeneratedCode() {
        assertThat(REPORT.findings()).noneMatch(f -> f.file().contains("GeneratedApi"));
        assertThat(REPORT.hotspots()).noneMatch(c -> c.id().contains("GeneratedApi"));
    }

    @Test
    void summarizesAndSortsBySeverity() {
        QualitySummary summary = REPORT.summary();
        assertThat(summary.classes()).isEqualTo(4);
        assertThat(summary.totalFindings()).isEqualTo(REPORT.findings().size());
        assertThat(summary.bySeverity().values().stream().mapToInt(Integer::intValue).sum())
                .isEqualTo(REPORT.findings().size());
        assertThat(summary.byDimension().values().stream().mapToInt(Integer::intValue).sum())
                .isEqualTo(REPORT.findings().size());
        assertThat(REPORT.findings()).extracting(QualityFinding::severity).isSortedAccordingTo(Enum::compareTo);
        assertThat(REPORT.hotspots()).first().extracting(ClassMetrics::id).isEqualTo("com.demo.service.UserService");
    }

    @Test
    void defaultThresholdsOnlyFlagWhatIsClearlyOff() {
        QualityReport report = analyze(QualityThresholds.defaults());
        assertThat(report.findings()).extracting(QualityFinding::ruleId)
                .containsOnly("QUA-03", "QUA-04", "QUA-05", "QUA-06", "QUA-08");
    }

    @Test
    void cleanShopFixtureHasNoArchitectureFindings() {
        ShopFixture shop = new ShopFixture();
        QualityReport report = new QualityAnalyzer().analyze(shop.sources, shop.architecture);
        assertThat(report.cycles()).isEmpty();
        assertThat(report.findings()).noneMatch(f -> f.dimension() == QualityDimension.ARCHITECTURE);
        assertThat(report.summary().classes()).isPositive();
        assertThat(report.summary().averageMethodComplexity()).isGreaterThanOrEqualTo(1.0);
    }

    private static List<QualityFinding> findings(String ruleId) {
        return REPORT.findings().stream().filter(f -> f.ruleId().equals(ruleId)).toList();
    }
}
