package ru.practicum.gateway.event.service;

import feign.FeignException;
import feign.Request;
import feign.Response;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.Test;
import ru.practicum.gateway.event.client.RequestCountsConfiguration;
import ru.practicum.gateway.event.client.RequestServiceClient;
import ru.practicum.gateway.exception.ServiceUnavailableException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RequestCountServiceTest {
    @Test
    void opensBreakerAfterFailuresAndFailsFastUntilRecovery() {
        RequestServiceClient client = mock(RequestServiceClient.class);
        CircuitBreaker breaker = new RequestCountsConfiguration().requestCountsCircuitBreaker();
        RequestCountService service = new RequestCountService(client, breaker);
        Request request = Request.create(Request.HttpMethod.GET, "/internal/requests/counts", Map.of(),
                null, StandardCharsets.UTF_8, null);
        FeignException failure = FeignException.errorStatus("counts", Response.builder()
                .status(503).reason("Unavailable").request(request).build());
        when(client.getConfirmedCounts(List.of(1L))).thenThrow(failure);

        for (int i = 0; i < 5; i++) {
            assertTrue(service.load(List.of(1L), false).isEmpty());
        }
        assertEquals(CircuitBreaker.State.OPEN, breaker.getState());
        assertTrue(service.load(List.of(1L), false).isEmpty());
        assertThrows(ServiceUnavailableException.class, () -> service.load(List.of(1L), true));
        verify(client, times(5)).getConfirmedCounts(List.of(1L));

        breaker.transitionToHalfOpenState();
        doReturn(Map.of(1L, 4L)).when(client).getConfirmedCounts(List.of(1L));
        assertEquals(4L, service.load(List.of(1L), false).get(1L));
        assertEquals(4L, service.load(List.of(1L), true).get(1L));
        assertEquals(CircuitBreaker.State.CLOSED, breaker.getState());
    }

    @Test
    void deduplicatesIdsAndTreatsEmptyResponseAsUnavailable() {
        RequestServiceClient client = mock(RequestServiceClient.class);
        RequestCountService service = new RequestCountService(client,
                new RequestCountsConfiguration().requestCountsCircuitBreaker());
        when(client.getConfirmedCounts(List.of(1L, 2L))).thenReturn(null);

        assertTrue(service.load(List.of(1L, 1L, 2L), false).isEmpty());
        assertThrows(ServiceUnavailableException.class, () -> service.load(List.of(1L, 1L, 2L), true));
        verify(client, times(2)).getConfirmedCounts(List.of(1L, 2L));
    }
}
