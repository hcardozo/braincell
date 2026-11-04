package com.braincell.client;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MavenRepositoryClientTest {

    @Test
    void recognizesStableAndPreReleaseVersions() {
        for (String stable : List.of("3.9.16", "33.0.0-jre", "33.0.0-android", "2.13.4.2", "6.4.4.Final", "1.0")) {
            assertThat(MavenRepositoryClient.isStableVersion(stable)).as(stable).isTrue();
        }
        for (String preRelease : List.of("4.0.0-rc-7", "2.17.0-rc1", "3.0.0-M1", "6.4.0.CR1", "1.0-beta-2",
                "2.0.0.Beta1", "1.0-SNAPSHOT", "5.0.0-alpha.3")) {
            assertThat(MavenRepositoryClient.isStableVersion(preRelease)).as(preRelease).isFalse();
        }
    }
}
