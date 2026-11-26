package ru.practicum.gateway.event.service;

import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import ru.practicum.gateway.event.client.RequestServiceClient;
import ru.practicum.gateway.exception.ServiceUnavailableException;

import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class RequestCountService {
    private final RequestServiceClient requestClient;
    private final CircuitBreaker requestCountsCircuitBreaker;

    public Map<Long, Long> load(List<Long> eventIds, boolean required) {
        if (eventIds.isEmpty()) {
            return Map.of();
        }
        try {
            return requestCountsCircuitBreaker.executeSupplier(() -> {
                Map<Long, Long> counts = requestClient.getConfirmedCounts(eventIds.stream().distinct().toList());
                if (counts == null) {
                    throw new ServiceUnavailableException("Request service returned an empty response");
                }
                return counts;
            });
        } catch (FeignException | CallNotPermittedException | ServiceUnavailableException exception) {
            if (required) {
                throw new ServiceUnavailableException("Request counts are required to filter available events", exception);
            }
            log.warn("Request counts unavailable; returning events with zero counts: {}", exception.toString());
            return Map.of();
        }
    }
}
