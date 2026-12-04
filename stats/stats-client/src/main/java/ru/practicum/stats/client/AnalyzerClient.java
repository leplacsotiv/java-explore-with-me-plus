package ru.practicum.stats.client;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Transport-independent queries: empty Optional means unavailable, a present empty list means no results. */
public interface AnalyzerClient {
    Optional<Map<Long, Double>> ratings(List<Long> eventIds);

    Optional<List<ScoredEvent>> recommendations(long userId, int maxResults);

    Optional<List<ScoredEvent>> similarEvents(long eventId, long userId, int maxResults);
}
