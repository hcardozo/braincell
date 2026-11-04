package com.braincell.service.security;

import com.braincell.model.DependencyInfo;
import com.braincell.model.MavenModule;
import com.braincell.model.security.SecurityFinding;
import com.braincell.model.security.Severity;
import com.braincell.service.architecture.ArchitectureAnalyzer;
import com.braincell.service.security.rules.*;
import com.braincell.service.source.ConfigIndex;
import com.braincell.service.source.JavaSourceIndex;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityRuleEdgeCasesTest {

    @Test
    void reportsEndpointsWithoutSpringSecurity() {
        SecurityContext context = context(Map.of("Api.java", """
                package demo;
                @RestController
                class Api {
                    @GetMapping("/ping") String ping() { return "pong"; }
                }
                """), Map.of(), List.of(dependency("org.springframework.boot", "spring-boot-starter-web")));

        assertThat(new MissingSpringSecurityRule().evaluate(context)).singleElement().satisfies(f -> {
            assertThat(f.severity()).isEqualTo(Severity.HIGH);
            assertThat(f.evidence()).isEqualTo("1 endpoints HTTP y ninguna dependencia de Spring Security");
        });
    }

    @Test
    void lowersCsrfSeverityForStatelessApisAndRecognizesAllSpellings() {
        SecurityContext context = context(Map.of("Config.java", """
                package demo;
                class Config {
                    void a(HttpSecurity http) { http.csrf().disable(); }
                    void b(HttpSecurity http) {
                        http.csrf(c -> c.disable())
                            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
                    }
                    void c(HttpSecurity http) { http.csrf(c -> c.ignoringRequestMatchers("/api/**")); }
                }
                """), Map.of(), List.of());

        List<SecurityFinding> findings = new CsrfDisabledRule().evaluate(context);
        assertThat(findings).hasSize(2).allMatch(f -> f.severity() == Severity.LOW);
    }

    @Test
    void ignoresSafeQueriesAndNonSqlStrings() {
        SecurityContext context = context(Map.of("Repo.java", """
                package demo;
                class Repo {
                    static final String TABLE = "orders";
                    void safe(EntityManager em, JdbcTemplate jdbc, String id) {
                        em.createQuery("select o from Order o where o.id = :id").setParameter("id", id);
                        jdbc.query("SELECT * FROM " + TABLE + " WHERE id = ?", mapper, id);
                        restTemplate.execute(baseUrl + "/orders", HttpMethod.GET, null, null);
                    }
                    void unsafe(EntityManager em, String name) {
                        em.createNativeQuery(String.format("select * from users where name = '%s'", name));
                        em.createQuery("from User u where u.name = '%s'".formatted(name));
                        String sql = "DELETE FROM users WHERE id = ";
                        sql += name;
                        jdbc.update(sql);
                    }
                }
                """), Map.of(), List.of());

        assertThat(new SqlConcatenationRule().evaluate(context))
                .extracting(SecurityFinding::line)
                .containsExactly(10, 11, 14);
    }

    @Test
    void reportsActuatorAsInfoWhenItIsNotADependencyAndOnlySensitiveEndpoints() {
        SecurityContext context = context(Map.of(), Map.of(
                "src/main/resources/application.properties", """
                        management.endpoints.web.exposure.include=health,info,env
                        management.endpoint.health.show-details=always
                        """), List.of());

        assertThat(new ActuatorExposureRule().evaluate(context))
                .extracting(SecurityFinding::title, SecurityFinding::severity)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("Endpoints sensibles de Actuator expuestos: env", Severity.INFO),
                        org.assertj.core.groups.Tuple.tuple("Health de Actuator muestra detalles a cualquier usuario", Severity.INFO));
    }

    @Test
    void detectsSecretValuePatternsUnderAnyKey() {
        SecurityContext context = context(Map.of(), Map.of(
                "src/main/resources/application.properties", """
                        cloud.aws.credentials.access=AKIAABCDEFGHIJKLMNOP
                        app.jwt.token-validity=3600
                        app.client.password=
                        app.github.secret=${GITHUB_SECRET}
                        """), List.of());

        assertThat(new HardcodedSecretRule().evaluate(context)).singleElement().satisfies(f -> {
            assertThat(f.title()).contains("clave de acceso AWS");
            assertThat(f.evidence()).isEqualTo("cloud.aws.credentials.access=AK****");
        });
    }

    @Test
    void allowsExplicitCorsOrigins() {
        SecurityContext context = context(Map.of("Api.java", """
                package demo;
                @RestController
                @CrossOrigin(origins = "https://shop.example.com")
                class Api {
                    @CrossOrigin(origins = "*", allowCredentials = "true")
                    @GetMapping("/open") String open() { return ""; }
                }
                """), Map.of(), List.of());

        assertThat(new CorsWildcardRule().evaluate(context)).singleElement()
                .satisfies(f -> assertThat(f.severity()).isEqualTo(Severity.HIGH));
    }

    private SecurityContext context(Map<String, String> java, Map<String, String> config, List<DependencyInfo> deps) {
        JavaSourceIndex sources = JavaSourceIndex.fromSources(java);
        return new SecurityContext(sources, ConfigIndex.fromContent(config), new ArchitectureAnalyzer().analyze(sources),
                List.of(new MavenModule("pom.xml", "demo", "demo", "1", "jar", null, null, List.of(), deps, List.of())));
    }

    private DependencyInfo dependency(String groupId, String artifactId) {
        return new DependencyInfo(groupId, artifactId, null, "1.0", "compile", "managed", false);
    }
}
