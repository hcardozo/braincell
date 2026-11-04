package com.braincell.service;

import com.braincell.client.MavenRepositoryClient;
import com.braincell.client.OsvClient;
import com.braincell.client.OsvVulnerability;
import com.braincell.model.*;
import org.apache.maven.artifact.versioning.ComparableVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;

/**
 * Checks the resolved Maven dependencies against OSV.dev and Maven Central.
 * Only direct and managed dependencies are checked; transitive ones are out of scope for the MVP.
 */
@Service
public class DependencySecurityService {

    private static final Logger log = LoggerFactory.getLogger(DependencySecurityService.class);

    private static final List<String> SEVERITIES = List.of("CRITICAL", "HIGH", "MEDIUM", "LOW", "UNKNOWN");

    // Keeps the number of simultaneous requests to public services low
    private static final int MAX_CONCURRENT_REQUESTS = 8;

    private final OsvClient osvClient;
    private final MavenRepositoryClient repositoryClient;

    public DependencySecurityService(OsvClient osvClient, MavenRepositoryClient repositoryClient) {
        this.osvClient = osvClient;
        this.repositoryClient = repositoryClient;
    }

    public DependencySecurityReport analyze(List<MavenModule> modules) {
        Map<String, DependencyInfo> unique = new TreeMap<>();
        Map<String, Set<String>> modulesByDependency = new HashMap<>();
        List<UnverifiableDependency> unverifiable = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        for (MavenModule module : modules) {
            for (DependencyInfo dep : module.dependencies()) {
                if (dep.internal()) {
                    continue;
                }
                String reason = unverifiableReason(dep);
                if (reason != null) {
                    unverifiable.add(new UnverifiableDependency(dep.coordinates(),
                            dep.resolvedVersion() != null ? dep.resolvedVersion() : dep.declaredVersion(),
                            module.path(), reason));
                    continue;
                }
                String key = dep.coordinates() + ":" + dep.resolvedVersion();
                unique.putIfAbsent(key, dep);
                modulesByDependency.computeIfAbsent(key, k -> new TreeSet<>()).add(module.path());
            }
        }

        List<DependencyInfo> dependencies = new ArrayList<>(unique.values());
        List<List<String>> vulnerabilityIds = queryVulnerabilities(dependencies, warnings);

        Set<String> allIds = new HashSet<>();
        vulnerabilityIds.forEach(allIds::addAll);
        Map<String, OsvVulnerability> details = fetchAll(allIds, osvClient::getVulnerability);
        Map<String, String> latestVersions = fetchAll(
                new HashSet<>(dependencies.stream().map(DependencyInfo::coordinates).toList()),
                coordinates -> {
                    String[] parts = coordinates.split(":", 2);
                    return repositoryClient.latestRelease(parts[0], parts[1]);
                });

        List<DependencyReport> reports = new ArrayList<>();
        for (int i = 0; i < dependencies.size(); i++) {
            DependencyInfo dep = dependencies.get(i);
            List<VulnerabilityFinding> findings = vulnerabilityIds.get(i).stream()
                    .map(id -> toFinding(id, details.get(id), dep))
                    .sorted(Comparator.comparingInt((VulnerabilityFinding f) -> SEVERITIES.indexOf(f.severity()))
                            .thenComparing(VulnerabilityFinding::id))
                    .toList();

            String latest = latestVersions.get(dep.coordinates());
            boolean outdated = latest != null
                    && new ComparableVersion(latest).compareTo(new ComparableVersion(dep.resolvedVersion())) > 0;

            reports.add(new DependencyReport(dep.groupId(), dep.artifactId(), dep.resolvedVersion(), dep.scope(),
                    List.copyOf(modulesByDependency.get(dep.coordinates() + ":" + dep.resolvedVersion())),
                    latest, outdated, recommendedVersion(findings), findings));
        }

        reports.sort(Comparator.comparingInt(this::worstSeverityRank)
                .thenComparing(DependencyReport::groupId)
                .thenComparing(DependencyReport::artifactId));

        return new DependencySecurityReport(summarize(reports, unverifiable.size()), reports, unverifiable, warnings);
    }

    private String unverifiableReason(DependencyInfo dep) {
        String version = dep.resolvedVersion();
        if (version == null) {
            return "Version could not be resolved";
        }
        if (version.endsWith("-SNAPSHOT")) {
            return "SNAPSHOT versions are not published to public vulnerability databases";
        }
        if (version.startsWith("[") || version.startsWith("(")) {
            return "Version ranges are not supported";
        }
        if ("system".equals(dep.scope())) {
            return "System-scoped dependencies point to local files";
        }
        return null;
    }

    private List<List<String>> queryVulnerabilities(List<DependencyInfo> dependencies, List<String> warnings) {
        try {
            return osvClient.queryBatch(dependencies.stream()
                    .map(dep -> new OsvClient.PackageVersion(dep.coordinates(), dep.resolvedVersion()))
                    .toList());
        } catch (RestClientException e) {
            log.warn("OSV.dev query failed", e);
            warnings.add("OSV.dev could not be reached, vulnerabilities were not checked: " + e.getMessage());
            return dependencies.stream().<List<String>>map(dep -> List.of()).toList();
        }
    }

    private VulnerabilityFinding toFinding(String id, OsvVulnerability vulnerability, DependencyInfo dep) {
        String url = "https://osv.dev/vulnerability/" + id;
        if (vulnerability == null) {
            return new VulnerabilityFinding(id, List.of(), "UNKNOWN", null, null, url);
        }
        // CVE ids first: they are the ones people search for
        List<String> aliases = vulnerability.aliases() == null ? List.of() : vulnerability.aliases().stream()
                .sorted(Comparator.comparing((String alias) -> !alias.startsWith("CVE-")))
                .toList();
        return new VulnerabilityFinding(
                id,
                aliases,
                vulnerability.normalizedSeverity(),
                vulnerability.summary(),
                vulnerability.fixedVersionFor(dep.coordinates(), dep.resolvedVersion()).orElse(null),
                url);
    }

    private String recommendedVersion(List<VulnerabilityFinding> findings) {
        return findings.stream()
                .map(VulnerabilityFinding::fixedIn)
                .filter(Objects::nonNull)
                .max(Comparator.comparing(ComparableVersion::new))
                .orElse(null);
    }

    private int worstSeverityRank(DependencyReport report) {
        return report.vulnerabilities().stream()
                .mapToInt(f -> SEVERITIES.indexOf(f.severity()))
                .min()
                .orElse(SEVERITIES.size());
    }

    private DependencySecuritySummary summarize(List<DependencyReport> reports, int unverifiableCount) {
        Map<String, Integer> bySeverity = new LinkedHashMap<>();
        SEVERITIES.forEach(severity -> bySeverity.put(severity, 0));
        reports.forEach(report -> report.vulnerabilities()
                .forEach(f -> bySeverity.merge(f.severity(), 1, Integer::sum)));

        return new DependencySecuritySummary(
                reports.size(),
                (int) reports.stream().filter(r -> !r.vulnerabilities().isEmpty()).count(),
                reports.stream().mapToInt(r -> r.vulnerabilities().size()).sum(),
                (int) reports.stream().filter(DependencyReport::outdated).count(),
                unverifiableCount,
                bySeverity);
    }

    private <K, V> Map<K, V> fetchAll(Set<K> keys, Function<K, Optional<V>> fetcher) {
        Map<K, V> results = new ConcurrentHashMap<>();
        Semaphore permits = new Semaphore(MAX_CONCURRENT_REQUESTS);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (K key : keys) {
                executor.submit(() -> {
                    permits.acquireUninterruptibly();
                    try {
                        fetcher.apply(key).ifPresent(value -> results.put(key, value));
                    } finally {
                        permits.release();
                    }
                });
            }
        }
        return results;
    }
}
