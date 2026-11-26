package ru.practicum.stats.client;

import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;
import ru.practicum.stats.dto.EndpointHit;
import ru.practicum.stats.dto.ViewStats;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

public class StatsClient {
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final String STATS_SERVICE = "stats-server";
    private final RestTemplate restTemplate;
    private final Supplier<String> serverUrl;

    // Явный URL для клиентов вне service discovery.
    public StatsClient(String serverUrl) {
        this(serverUrl, new RestTemplate());
    }

    public StatsClient(String serverUrl, RestTemplate restTemplate) {
        this(() -> Objects.requireNonNull(serverUrl), restTemplate);
    }

    // Используется main-service: адрес ищется при каждом HTTP-вызове.
    public StatsClient(DiscoveryClient discoveryClient) {
        this(discoveryClient, discoveryRestTemplate());
    }

    public StatsClient(DiscoveryClient discoveryClient, RestTemplate restTemplate) {
        this(() -> findStatsServer(discoveryClient), restTemplate);
    }

    private StatsClient(Supplier<String> serverUrl, RestTemplate restTemplate) {
        this.serverUrl = Objects.requireNonNull(serverUrl);
        this.restTemplate = Objects.requireNonNull(restTemplate);
    }

    private static RestTemplate discoveryRestTemplate() {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(2_000);
        requestFactory.setReadTimeout(3_000);
        return new RestTemplate(requestFactory);
    }

    private static String findStatsServer(DiscoveryClient discoveryClient) {
        List<ServiceInstance> instances = discoveryClient.getInstances(STATS_SERVICE);
        if (instances == null || instances.isEmpty()) {
            throw new RestClientException("В реестре не найден доступный stats-server");
        }
        return instances.get(0).getUri().toString();
    }

    public void saveHit(String app, String uri, String ip) {
        EndpointHit hit = EndpointHit.builder()
                .app(app)
                .uri(uri)
                .ip(ip)
                .timestamp(LocalDateTime.now().format(FORMATTER))
                .build();

        saveHit(hit);
    }

    public void saveHit(EndpointHit hit) {
        restTemplate.postForEntity(serverUrl.get() + "/hit", hit, Void.class);
    }

    public List<ViewStats> getStats(LocalDateTime start, LocalDateTime end, List<String> uris, Boolean unique) {
        String startStr = start.format(FORMATTER);
        String endStr = end.format(FORMATTER);

        UriComponentsBuilder urlBuild = UriComponentsBuilder.fromHttpUrl(serverUrl.get() + "/stats")
                .queryParam("start", startStr)
                .queryParam("end", endStr);
        if (uris != null && !uris.isEmpty()) {
            urlBuild.queryParam("uris", uris.toArray());
        }

        if (Boolean.TRUE.equals(unique)) {
            urlBuild.queryParam("unique", true);
        }

        ResponseEntity<List<ViewStats>> response = restTemplate.exchange(
                urlBuild.build().encode().toUri(),
                HttpMethod.GET,
                HttpEntity.EMPTY,
                new ParameterizedTypeReference<>() {
                }
        );

        return response.getBody() == null ? List.of() : response.getBody();
    }
}
