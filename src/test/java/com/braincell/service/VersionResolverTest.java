package com.braincell.service;

import com.braincell.client.MavenRepositoryClient;
import org.apache.maven.model.Model;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VersionResolverTest {

    private MavenRepositoryClient repositoryClient;
    private VersionResolver resolver;

    @BeforeEach
    void setUp() {
        repositoryClient = mock(MavenRepositoryClient.class);
        when(repositoryClient.fetchPom(any(), any(), any())).thenReturn(Optional.empty());
        resolver = new VersionResolver(repositoryClient);
    }

    @Test
    void resolvesVersionsFromRemoteParentAndImportedBom() throws Exception {
        when(repositoryClient.fetchPom("org.example", "parent", "1.0")).thenReturn(Optional.of(pom("""
                <project>
                  <groupId>org.example</groupId><artifactId>parent</artifactId><version>1.0</version>
                  <properties><jackson.version>2.15.0</jackson.version></properties>
                  <dependencyManagement><dependencies>
                    <dependency><groupId>com.fasterxml.jackson.core</groupId><artifactId>jackson-databind</artifactId><version>${jackson.version}</version></dependency>
                    <dependency><groupId>org.example</groupId><artifactId>bom</artifactId><version>3.0</version><type>pom</type><scope>import</scope></dependency>
                  </dependencies></dependencyManagement>
                </project>
                """)));
        when(repositoryClient.fetchPom("org.example", "bom", "3.0")).thenReturn(Optional.of(pom("""
                <project>
                  <groupId>org.example</groupId><artifactId>bom</artifactId><version>3.0</version>
                  <dependencyManagement><dependencies>
                    <dependency><groupId>org.yaml</groupId><artifactId>snakeyaml</artifactId><version>1.33</version></dependency>
                    <dependency><groupId>com.fasterxml.jackson.core</groupId><artifactId>jackson-databind</artifactId><version>9.9.9</version></dependency>
                  </dependencies></dependencyManagement>
                </project>
                """)));

        Model child = pom("""
                <project>
                  <parent><groupId>org.example</groupId><artifactId>parent</artifactId><version>1.0</version></parent>
                  <artifactId>app</artifactId>
                  <properties><jackson.version>2.17.1</jackson.version></properties>
                  <dependencies>
                    <dependency><groupId>com.fasterxml.jackson.core</groupId><artifactId>jackson-databind</artifactId></dependency>
                    <dependency><groupId>org.yaml</groupId><artifactId>snakeyaml</artifactId></dependency>
                  </dependencies>
                </project>
                """);

        VersionResolver.EffectivePom effective = resolver.resolve(child, parent -> Optional.empty());

        assertThat(effective.groupId()).isEqualTo("org.example");
        assertThat(effective.version()).isEqualTo("1.0");
        // the child property overrides the parent one, and explicit management beats the BOM
        assertThat(effective.managedVersions())
                .containsEntry("com.fasterxml.jackson.core:jackson-databind", "2.17.1")
                .containsEntry("org.yaml:snakeyaml", "1.33");
        assertThat(effective.dependencies()).containsOnlyKeys(
                "com.fasterxml.jackson.core:jackson-databind", "org.yaml:snakeyaml");
        assertThat(effective.warnings()).isEmpty();
    }

    @Test
    void prefersLocalParentAndReportsMissingParent() throws Exception {
        Model localParent = pom("""
                <project>
                  <groupId>org.local</groupId><artifactId>root</artifactId><version>2.0</version>
                  <parent><groupId>org.missing</groupId><artifactId>gone</artifactId><version>1</version></parent>
                  <properties><lib.version>4.2</lib.version></properties>
                </project>
                """);
        Model child = pom("""
                <project>
                  <parent><groupId>org.local</groupId><artifactId>root</artifactId><version>2.0</version></parent>
                  <artifactId>module-a</artifactId>
                </project>
                """);

        VersionResolver.EffectivePom effective = resolver.resolve(child,
                parent -> "root".equals(parent.getArtifactId()) ? Optional.of(localParent) : Optional.empty());

        assertThat(effective.properties()).containsEntry("lib.version", "4.2");
        assertThat(effective.warnings()).containsExactly("Parent POM not found: org.missing:gone:pom:1");
    }

    @Test
    void interpolatesNestedPropertiesAndLeavesUnknownOnes() {
        Map<String, String> properties = Map.of("a", "${b}", "b", "1.2");
        assertThat(VersionResolver.interpolate("${a}", properties)).isEqualTo("1.2");
        assertThat(VersionResolver.interpolate("${unknown}", properties)).isEqualTo("${unknown}");
    }

    static Model pom(String xml) throws Exception {
        return new MavenXpp3Reader().read(new StringReader(xml), false);
    }
}
