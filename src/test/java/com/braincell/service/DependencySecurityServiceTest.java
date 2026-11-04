package com.braincell.service;

import com.braincell.client.MavenRepositoryClient;
import com.braincell.client.OsvClient;
import com.braincell.client.OsvVulnerability;
import com.braincell.model.DependencyInfo;
import com.braincell.model.DependencyReport;
import com.braincell.model.DependencySecurityReport;
import com.braincell.model.MavenModule;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DependencySecurityServiceTest {

    private static final DependencyInfo LOG4J = new DependencyInfo(
            "org.apache.logging.log4j", "log4j-core", "2.14.1", "2.14.1", "compile", "declared", false);
    private static final DependencyInfo LOMBOK = new DependencyInfo(
            "org.projectlombok", "lombok", null, "1.18.34", "provided", "managed", false);

    private final OsvClient osvClient = mock(OsvClient.class);
    private final MavenRepositoryClient repositoryClient = mock(MavenRepositoryClient.class);
    private final DependencySecurityService service = new DependencySecurityService(osvClient, repositoryClient);

    @Test
    void reportsVulnerableOutdatedAndUnverifiableDependencies() {
        MavenModule module = module(List.of(LOG4J, LOMBOK,
                new DependencyInfo("g", "other-module", "1.0", "1.0", "compile", "declared", true),
                new DependencyInfo("x", "unknown", null, null, "compile", "unresolved", false),
                new DependencyInfo("x", "snap", "1.0-SNAPSHOT", "1.0-SNAPSHOT", "compile", "declared", false)));

        when(osvClient.queryBatch(any())).thenReturn(List.of(List.of("GHSA-jfh8-c2jp-5v3q"), List.of()));
        when(osvClient.getVulnerability("GHSA-jfh8-c2jp-5v3q")).thenReturn(Optional.of(new OsvVulnerability(
                "GHSA-jfh8-c2jp-5v3q", "Remote code injection in Log4j", List.of("CVE-2021-44228"),
                Map.of("severity", "CRITICAL"),
                List.of(new OsvVulnerability.Affected(
                        new OsvVulnerability.AffectedPackage("Maven", "org.apache.logging.log4j:log4j-core"),
                        List.of(new OsvVulnerability.Range("ECOSYSTEM", List.of(
                                new OsvVulnerability.Event("2.13.0", null),
                                new OsvVulnerability.Event(null, "2.15.0")))))))));
        when(repositoryClient.latestRelease(anyString(), anyString())).thenReturn(Optional.empty());
        when(repositoryClient.latestRelease("org.apache.logging.log4j", "log4j-core")).thenReturn(Optional.of("2.25.2"));
        when(repositoryClient.latestRelease("org.projectlombok", "lombok")).thenReturn(Optional.of("1.18.34"));

        DependencySecurityReport report = service.analyze(List.of(module));

        assertThat(report.summary().analyzedDependencies()).isEqualTo(2);
        assertThat(report.summary().vulnerableDependencies()).isEqualTo(1);
        assertThat(report.summary().vulnerabilitiesBySeverity()).containsEntry("CRITICAL", 1);
        assertThat(report.summary().outdatedDependencies()).isEqualTo(1);
        assertThat(report.unverifiable()).hasSize(2);

        DependencyReport log4j = report.dependencies().getFirst();
        assertThat(log4j.artifactId()).isEqualTo("log4j-core");
        assertThat(log4j.outdated()).isTrue();
        assertThat(log4j.recommendedVersion()).isEqualTo("2.15.0");
        assertThat(log4j.vulnerabilities().getFirst().aliases()).containsExactly("CVE-2021-44228");
        assertThat(report.dependencies().get(1).outdated()).isFalse();
    }

    @Test
    void keepsWorkingWhenOsvIsUnavailable() {
        when(osvClient.queryBatch(any())).thenThrow(new ResourceAccessException("timeout"));
        when(repositoryClient.latestRelease(anyString(), anyString())).thenReturn(Optional.empty());

        DependencySecurityReport report = service.analyze(List.of(module(List.of(LOG4J))));

        assertThat(report.dependencies()).hasSize(1);
        assertThat(report.dependencies().getFirst().vulnerabilities()).isEmpty();
        assertThat(report.warnings()).singleElement().asString().contains("OSV.dev could not be reached");
    }

    private MavenModule module(List<DependencyInfo> dependencies) {
        return new MavenModule("pom.xml", "g", "app", "1.0", "jar", null, null, List.of(), dependencies, List.of());
    }
}
