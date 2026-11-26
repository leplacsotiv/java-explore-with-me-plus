package ru.practicum.stats.client;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import ru.practicum.stats.dto.EndpointHit;

import java.net.URI;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class StatsClientDiscoveryTests {

    @Test
    void discoversActualInstanceAgainForEachRequest() {
        DiscoveryClient discovery = mock(DiscoveryClient.class);
        ServiceInstance first = mock(ServiceInstance.class);
        ServiceInstance second = mock(ServiceInstance.class);
        when(first.getUri()).thenReturn(URI.create("http://127.0.0.1:51111"));
        when(second.getUri()).thenReturn(URI.create("http://127.0.0.1:52222"));
        when(discovery.getInstances("stats-server"))
                .thenReturn(List.of(first), List.of(second));

        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.createServer(restTemplate);
        server.expect(requestTo("http://127.0.0.1:51111/hit"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CREATED));
        server.expect(requestTo("http://127.0.0.1:52222/hit"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CREATED));

        StatsClient client = new StatsClient(discovery, restTemplate);
        EndpointHit hit = EndpointHit.builder()
                .app("main-service")
                .uri("/events/1")
                .ip("127.0.0.1")
                .timestamp("2026-11-21 14:00:00")
                .build();
        client.saveHit(hit);
        client.saveHit(hit);

        server.verify();
        verify(discovery, times(2)).getInstances("stats-server");
    }

    @Test
    void getsStatisticsFromDiscoveredAddress() {
        DiscoveryClient discovery = mock(DiscoveryClient.class);
        ServiceInstance instance = mock(ServiceInstance.class);
        when(instance.getUri()).thenReturn(URI.create("http://127.0.0.1:53333"));
        when(discovery.getInstances("stats-server")).thenReturn(List.of(instance));

        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.createServer(restTemplate);
        server.expect(requestTo("http://127.0.0.1:53333/stats?start=2026-11-21%2000:00:00&end=2026-11-21%2023:59:59"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.OK)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .body("[]"));

        StatsClient client = new StatsClient(discovery, restTemplate);
        org.assertj.core.api.Assertions.assertThat(client.getStats(
                LocalDateTime.of(2026, 11, 21, 0, 0),
                LocalDateTime.of(2026, 11, 21, 23, 59, 59),
                List.of(), false)).isEmpty();
        server.verify();
        verify(discovery).getInstances("stats-server");
    }

    @Test
    void failsClearlyWhenNothingIsRegistered() {
        DiscoveryClient discovery = mock(DiscoveryClient.class);
        when(discovery.getInstances("stats-server")).thenReturn(List.of());
        StatsClient client = new StatsClient(discovery, new RestTemplate());

        assertThatThrownBy(() -> client.saveHit("main-service", "/events/1", "127.0.0.1"))
                .isInstanceOf(RestClientException.class)
                .hasMessageContaining("stats-server");
        assertThatThrownBy(() -> client.getStats(
                LocalDateTime.of(2026, 11, 21, 0, 0),
                LocalDateTime.of(2026, 11, 21, 23, 59), List.of(), false))
                .isInstanceOf(RestClientException.class)
                .hasMessageContaining("stats-server");
    }
}
