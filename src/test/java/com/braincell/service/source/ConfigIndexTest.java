package com.braincell.service.source;

import com.braincell.service.source.ConfigIndex.ConfigProperty;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class ConfigIndexTest {

    @Test
    void flattensYamlKeepingLinesProfilesAndLists() {
        ConfigIndex index = ConfigIndex.fromContent(Map.of("src/main/resources/application.yml", """
                server:
                  port: 8080
                app:
                  origins:
                    - https://a.com
                    - https://b.com
                ---
                spring:
                  config:
                    activate:
                      on-profile: prod
                server:
                  port: 80
                """));

        assertThat(index.all()).extracting(ConfigProperty::key, ConfigProperty::value, ConfigProperty::line, ConfigProperty::profile)
                .containsExactly(
                        tuple("server.port", "8080", 2, null),
                        tuple("app.origins", "https://a.com,https://b.com", 4, null),
                        tuple("spring.config.activate.on-profile", "prod", 11, "prod"),
                        tuple("server.port", "80", 13, "prod"));
    }

    @Test
    void parsesPropertiesWithSeparatorsContinuationsAndDocuments() {
        ConfigIndex index = ConfigIndex.fromContent(Map.of("config/application-dev.properties", """
                # comment
                a.b=1
                c.d : two words
                e.f \\
                  continued
                #---
                spring.config.activate.on-profile=local
                g=3
                """));

        assertThat(index.all()).extracting(ConfigProperty::key, ConfigProperty::value, ConfigProperty::line, ConfigProperty::profile)
                .containsExactly(
                        tuple("a.b", "1", 2, "dev"),
                        tuple("c.d", "two words", 3, "dev"),
                        tuple("e.f", "continued", 4, "dev"),
                        tuple("spring.config.activate.on-profile", "local", 7, "local"),
                        tuple("g", "3", 8, "local"));
    }

    @Test
    void findsKeysWithRelaxedBindingAndReportsBrokenFiles() {
        ConfigIndex index = ConfigIndex.fromContent(Map.of(
                "application.properties", "management.endpoints.web.exposure.INCLUDE=*",
                "application-broken.yml", "a: [unclosed"));

        assertThat(index.find("management.endpoints.web.exposure.include")).hasSize(1);
        assertThat(index.warnings()).singleElement().asString().startsWith("Could not parse application-broken.yml");
    }

    @Test
    void selectsOnlySpringConfigurationFiles() {
        assertThat(ConfigIndex.isConfigFile("src/main/resources/application.yml")).isTrue();
        assertThat(ConfigIndex.isConfigFile("src/main/resources/application-prod.yaml")).isTrue();
        assertThat(ConfigIndex.isConfigFile("src/main/resources/bootstrap.properties")).isTrue();
        assertThat(ConfigIndex.isConfigFile("src/main/resources/messages.properties")).isFalse();
        assertThat(ConfigIndex.isConfigFile("target/classes/application.yml")).isFalse();
    }

    @Test
    void masksUrlCredentials() {
        assertThat(ConfigIndex.maskUrlCredentials("jdbc:mysql://root:secret@db:3306/app?password=x&ssl=true"))
                .isEqualTo("jdbc:mysql://root:****@db:3306/app?password=****&ssl=true");
    }
}
