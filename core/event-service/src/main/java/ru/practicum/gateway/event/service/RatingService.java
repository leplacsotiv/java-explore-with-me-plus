package ru.practicum.gateway.event.service;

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
        return analyzerClient.ratings(eventIds.stream().distinct().toList()).orElseGet(() -> {
            log.warn("Ratings unavailable, returning zero ratings");
            return Map.of();
        });
    }
}
