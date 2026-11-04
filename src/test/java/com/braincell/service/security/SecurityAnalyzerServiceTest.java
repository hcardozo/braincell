package com.braincell.service.security;

import com.braincell.fixtures.ShopFixture;
import com.braincell.model.security.SecurityFinding;
import com.braincell.model.security.SecurityReport;
import com.braincell.model.security.Severity;
import com.braincell.service.security.rules.CsrfDisabledRule;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class SecurityAnalyzerServiceTest {

    private static final ShopFixture SHOP = new ShopFixture();
    private static final SecurityReport REPORT = ShopFixture.securityAnalyzer().analyze(SHOP.securityContext());

    @Test
    void detectsHardcodedSecretsWithoutDisclosingThem() {
        assertThat(findings("SEC-01"))
                .extracting(SecurityFinding::severity, SecurityFinding::file, SecurityFinding::line, SecurityFinding::evidence)
                .containsExactlyInAnyOrder(
                        tuple(Severity.HIGH, "src/main/resources/application.yml", 5, "spring.datasource.password=Su****"),
                        tuple(Severity.MEDIUM, "src/main/resources/application.yml", 21, "app.api-key=${…:de****}"),
                        tuple(Severity.HIGH, "src/main/resources/application.yml", 28,
                                "spring.datasource.url=jdbc:postgresql://admin:****@db.prod:5432/shop"),
                        tuple(Severity.LOW, "src/test/resources/application.properties", 1, "spring.datasource.password=te****"));
        // ${JWT_SECRET} and jwt.token-expiration are not findings
        assertThat(REPORT.findings()).noneMatch(f -> f.evidence().contains("SuperSecret123") || f.evidence().contains("pa55word"));
    }

    @Test
    void detectsSqlConcatenationThroughALocalVariableButNotBoundParameters() {
        assertThat(findings("SEC-02")).singleElement().satisfies(f -> {
            assertThat(f.severity()).isEqualTo(Severity.HIGH);
            assertThat(f.file()).isEqualTo("src/main/java/com/shop/service/OrderServiceImpl.java");
            assertThat(f.componentId()).isEqualTo("com.shop.service.OrderServiceImpl");
            assertThat(f.evidence()).startsWith("queryForList(\"SELECT * FROM orders WHERE status = '\" + status");
        });
    }

    @Test
    void detectsWebConfigurationIssues() {
        assertThat(findings("SEC-03")).extracting(SecurityFinding::severity, SecurityFinding::componentId)
                .containsExactly(tuple(Severity.MEDIUM, "com.shop.config.SecurityConfig"));
        assertThat(findings("SEC-04")).extracting(SecurityFinding::title, SecurityFinding::severity)
                .containsExactlyInAnyOrder(
                        tuple("@CrossOrigin sin origins: permite cualquier origen", Severity.MEDIUM),
                        tuple("Configuración CORS abierta a cualquier origen (\"*\")", Severity.HIGH));
        assertThat(findings("SEC-06")).extracting(SecurityFinding::title)
                .containsExactly("Spring Security permite todas las peticiones sin autenticación");
    }

    @Test
    void detectsRiskyConfiguration() {
        assertThat(findings("SEC-05")).extracting(SecurityFinding::severity, SecurityFinding::line)
                .containsExactly(tuple(Severity.HIGH, 16));
        assertThat(findings("SEC-07")).extracting(SecurityFinding::severity).containsExactly(Severity.MEDIUM);
        assertThat(findings("SEC-08")).extracting(SecurityFinding::severity, SecurityFinding::line)
                .containsExactly(tuple(Severity.MEDIUM, 3), tuple(Severity.LOW, 2));
    }

    @Test
    void sortsBySeverityAndSummarizes() {
        assertThat(REPORT.findings()).extracting(SecurityFinding::severity).isSortedAccordingTo(Enum::compareTo);
        assertThat(REPORT.summary().totalFindings()).isEqualTo(REPORT.findings().size());
        assertThat(REPORT.summary().bySeverity().values().stream().mapToInt(Integer::intValue).sum())
                .isEqualTo(REPORT.findings().size());
    }

    @Test
    void keepsRunningWhenARuleFails() {
        SecurityRule broken = context -> {
            throw new IllegalStateException("boom");
        };
        SecurityReport report = new SecurityAnalyzerService(List.of(broken, new CsrfDisabledRule()))
                .analyze(SHOP.securityContext());
        assertThat(report.findings()).extracting(SecurityFinding::ruleId).containsExactly("SEC-03");
    }

    private List<SecurityFinding> findings(String ruleId) {
        return REPORT.findings().stream().filter(f -> f.ruleId().equals(ruleId)).toList();
    }
}
