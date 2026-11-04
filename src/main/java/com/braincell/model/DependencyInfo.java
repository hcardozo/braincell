package com.braincell.model;

/**
 * A dependency declared in a pom.xml.
 *
 * @param declaredVersion version as written in the pom (may be null or contain ${...})
 * @param resolvedVersion effective version, or null when it could not be resolved
 * @param versionSource   "declared", "property", "managed" or "unresolved"
 * @param internal        true when the dependency is another module of the same repository
 */
public record DependencyInfo(
        String groupId,
        String artifactId,
        String declaredVersion,
        String resolvedVersion,
        String scope,
        String versionSource,
        boolean internal
) {
    public String coordinates() {
        return groupId + ":" + artifactId;
    }
}
