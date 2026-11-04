package com.braincell.client;

import org.apache.maven.artifact.versioning.ComparableVersion;
import org.apache.maven.model.Model;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Reads POMs and version metadata from a Maven repository (Maven Central by default).
 * Results are cached in memory: published artifacts never change.
 */
@Component
public class MavenRepositoryClient {

    private static final Logger log = LoggerFactory.getLogger(MavenRepositoryClient.class);

    private static final Pattern PRE_RELEASE = Pattern.compile(
            "(?i).*[.-](snapshot|alpha|beta|rc|cr|m|milestone|preview|ea)([.-]?\\d+)?([.-].*)?$");

    private final RestClient restClient;
    private final String repositoryUrl;
    private final Map<String, Optional<Model>> pomCache = new ConcurrentHashMap<>();
    private final Map<String, Optional<String>> latestCache = new ConcurrentHashMap<>();

    public MavenRepositoryClient(RestClient.Builder builder,
                                 @Value("${braincell.maven.repository-url}") String repositoryUrl,
                                 @Value("${braincell.http.connect-timeout}") Duration connectTimeout,
                                 @Value("${braincell.http.read-timeout}") Duration readTimeout) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeout);
        requestFactory.setReadTimeout(readTimeout);
        this.restClient = builder.requestFactory(requestFactory)
                .defaultHeader("User-Agent", "BrainCell")
                .build();
        this.repositoryUrl = repositoryUrl.endsWith("/") ? repositoryUrl : repositoryUrl + "/";
    }

    public Optional<Model> fetchPom(String groupId, String artifactId, String version) {
        if (groupId == null || artifactId == null || version == null || version.contains("${")) {
            return Optional.empty();
        }
        String key = groupId + ":" + artifactId + ":" + version;
        Optional<Model> cached = pomCache.get(key);
        if (cached != null) {
            return cached;
        }
        String path = artifactPath(groupId, artifactId) + version + "/" + artifactId + "-" + version + ".pom";
        try {
            Optional<Model> model = download(path).flatMap(body -> parsePom(body, key));
            pomCache.put(key, model);
            return model;
        } catch (RestClientException e) {
            log.warn("Could not download POM {}: {}", key, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Highest stable (non SNAPSHOT, alpha, beta, RC, milestone...) version published.
     */
    public Optional<String> latestRelease(String groupId, String artifactId) {
        String key = groupId + ":" + artifactId;
        Optional<String> cached = latestCache.get(key);
        if (cached != null) {
            return cached;
        }
        try {
            Optional<String> latest = download(artifactPath(groupId, artifactId) + "maven-metadata.xml")
                    .map(this::parseVersions)
                    .flatMap(versions -> versions.stream()
                            .filter(MavenRepositoryClient::isStableVersion)
                            .max((a, b) -> new ComparableVersion(a).compareTo(new ComparableVersion(b))));
            latestCache.put(key, latest);
            return latest;
        } catch (RestClientException e) {
            log.warn("Could not download metadata for {}: {}", key, e.getMessage());
            return Optional.empty();
        }
    }

    static boolean isStableVersion(String version) {
        return !PRE_RELEASE.matcher(version).matches();
    }

    private String artifactPath(String groupId, String artifactId) {
        return groupId.replace('.', '/') + "/" + artifactId + "/";
    }

    /**
     * @return empty when the file does not exist (404)
     * @throws RestClientException on any other failure, so that it is not cached
     */
    private Optional<String> download(String path) {
        try {
            return Optional.ofNullable(restClient.get()
                    .uri(URI.create(repositoryUrl + path))
                    .retrieve()
                    .body(String.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    private Optional<Model> parsePom(String body, String key) {
        try {
            return Optional.of(new MavenXpp3Reader().read(new StringReader(body), false));
        } catch (Exception e) {
            log.warn("Could not parse POM {}: {}", key, e.getMessage());
            return Optional.empty();
        }
    }

    private List<String> parseVersions(String metadataXml) {
        List<String> versions = new ArrayList<>();
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setExpandEntityReferences(false);
            Document document = factory.newDocumentBuilder().parse(new InputSource(new StringReader(metadataXml)));
            NodeList nodes = document.getElementsByTagName("version");
            for (int i = 0; i < nodes.getLength(); i++) {
                versions.add(nodes.item(i).getTextContent().trim());
            }
        } catch (Exception e) {
            log.warn("Could not parse maven-metadata.xml: {}", e.getMessage());
        }
        return versions;
    }
}
