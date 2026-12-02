package ru.practicum.gateway.event.service;

import io.grpc.StatusRuntimeException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import ru.practicum.stats.client.AnalyzerClient;

import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class RatingService {
    private final AnalyzerClient analyzerClient;

    public Map<Long, Double> load(List<Long> eventIds) {
        if (eventIds.isEmpty()) {
            return Map.of();
        }
        try {
            return analyzerClient.ratings(eventIds.stream().distinct().toList());
        } catch (StatusRuntimeException exception) {
            log.warn("Ratings unavailable, returning zero ratings: {}", exception.getStatus());
            return Map.of();
        }
    }
}
