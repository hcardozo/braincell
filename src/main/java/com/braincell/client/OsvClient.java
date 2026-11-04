package com.braincell.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client for the OSV.dev vulnerability database (https://google.github.io/osv.dev/api/).
 */
@Component
public class OsvClient {

    private static final Logger log = LoggerFactory.getLogger(OsvClient.class);

    // OSV accepts up to 1000 queries per batch
    private static final int BATCH_SIZE = 500;

    private final RestClient restClient;
    private final Map<String, Optional<OsvVulnerability>> vulnerabilityCache = new ConcurrentHashMap<>();

    public OsvClient(RestClient.Builder builder,
                     @Value("${braincell.osv.url}") String osvUrl,
                     @Value("${braincell.http.connect-timeout}") Duration connectTimeout,
                     @Value("${braincell.http.read-timeout}") Duration readTimeout) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeout);
        requestFactory.setReadTimeout(readTimeout);
        this.restClient = builder.baseUrl(osvUrl)
                .requestFactory(requestFactory)
                .defaultHeader("User-Agent", "BrainCell")
                .build();
    }

    /**
     * @param name Maven package name in "groupId:artifactId" form
     */
    public record PackageVersion(String name, String version) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BatchResponse(List<BatchResult> results) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BatchResult(List<VulnerabilityRef> vulns) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record VulnerabilityRef(String id) {}

    /**
     * Returns the vulnerability ids affecting each package, in the same order as {@code packages}.
     *
     * @throws org.springframework.web.client.RestClientException if OSV.dev cannot be reached
     */
    public List<List<String>> queryBatch(List<PackageVersion> packages) {
        List<List<String>> ids = new ArrayList<>(packages.size());
        for (int start = 0; start < packages.size(); start += BATCH_SIZE) {
            List<PackageVersion> batch = packages.subList(start, Math.min(start + BATCH_SIZE, packages.size()));
            List<Map<String, Object>> queries = batch.stream()
                    .map(p -> Map.<String, Object>of(
                            "package", Map.of("ecosystem", "Maven", "name", p.name()),
                            "version", p.version()))
                    .toList();

            BatchResponse response = restClient.post()
                    .uri("/v1/querybatch")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("queries", queries))
                    .retrieve()
                    .body(BatchResponse.class);

            List<BatchResult> results = response == null || response.results() == null ? List.of() : response.results();
            for (int i = 0; i < batch.size(); i++) {
                BatchResult result = i < results.size() ? results.get(i) : null;
                ids.add(result == null || result.vulns() == null
                        ? List.of()
                        : result.vulns().stream().map(VulnerabilityRef::id).toList());
            }
        }
        return ids;
    }

    public Optional<OsvVulnerability> getVulnerability(String id) {
        Optional<OsvVulnerability> cached = vulnerabilityCache.get(id);
        if (cached != null) {
            return cached;
        }
        try {
            Optional<OsvVulnerability> vulnerability = Optional.ofNullable(restClient.get()
                    .uri("/v1/vulns/{id}", id)
                    .retrieve()
                    .body(OsvVulnerability.class));
            vulnerabilityCache.put(id, vulnerability);
            return vulnerability;
        } catch (Exception e) {
            // Not cached so that a transient failure is retried on the next analysis
            log.warn("Could not fetch vulnerability {}: {}", id, e.getMessage());
            return Optional.empty();
        }
    }
}
