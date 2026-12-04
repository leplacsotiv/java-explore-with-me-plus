package ru.practicum.ewm.stats.analyzer;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class RecommendationService {
    private static final Comparator<Recommendation> SCORE_ORDER =
            Comparator.comparingDouble(Recommendation::score).reversed().thenComparingLong(Recommendation::eventId);
    private final AnalyzerRepository repository;
    private final int recentHistoryLimit;
    private final int neighbors;
    private final int maxResultsLimit;

    public RecommendationService(AnalyzerRepository repository,
                                 @Value("${analyzer.recent-history-limit:20}") int recentHistoryLimit,
                                 @Value("${analyzer.neighbors:10}") int neighbors,
                                 @Value("${analyzer.max-results-limit:1000}") int maxResultsLimit) {
        if (recentHistoryLimit <= 0 || neighbors <= 0 || maxResultsLimit <= 0) {
            throw new IllegalArgumentException("Analyzer limits must be positive");
        }
        this.repository = repository;
        this.recentHistoryLimit = recentHistoryLimit;
        this.neighbors = neighbors;
        this.maxResultsLimit = maxResultsLimit;
    }

    public List<Recommendation> recommendations(long userId, int maxResults) {
        AnalyzerValidation.requirePositive(userId);
        validateLimit(maxResults);
        List<Interaction> history = repository.findHistory(userId);
        if (history.isEmpty()) {
            return List.of();
        }
        Map<Long, Double> weights = history.stream()
                .collect(Collectors.toMap(Interaction::eventId, Interaction::weight));
        Set<Long> recent = new HashSet<>(history.stream().limit(recentHistoryLimit).map(Interaction::eventId).toList());
        Map<Long, Double> candidateScores = new HashMap<>();
        for (Similarity similarity : repository.findSimilarities(recent)) {
            if (recent.contains(similarity.eventA()) && !weights.containsKey(similarity.eventB())) {
                candidateScores.merge(similarity.eventB(), similarity.score(), Math::max);
            }
            if (recent.contains(similarity.eventB()) && !weights.containsKey(similarity.eventA())) {
                candidateScores.merge(similarity.eventA(), similarity.score(), Math::max);
            }
        }
        // The course first selects N candidates by similarity, then predicts their scores.
        List<Long> candidates = candidateScores.entrySet().stream()
                .map(entry -> new Recommendation(entry.getKey(), entry.getValue()))
                .sorted(SCORE_ORDER).limit(maxResults).map(Recommendation::eventId).toList();
        if (candidates.isEmpty()) {
            return List.of();
        }
        Map<Long, List<Recommendation>> knownNeighbors = new HashMap<>();
        for (Similarity similarity : repository.findNeighbors(candidates, weights.keySet())) {
            if (weights.containsKey(similarity.eventA())) {
                knownNeighbors.computeIfAbsent(similarity.eventB(), key -> new ArrayList<>())
                        .add(new Recommendation(similarity.eventA(), similarity.score()));
            } else if (weights.containsKey(similarity.eventB())) {
                knownNeighbors.computeIfAbsent(similarity.eventA(), key -> new ArrayList<>())
                        .add(new Recommendation(similarity.eventB(), similarity.score()));
            }
        }
        List<Recommendation> predictions = new ArrayList<>();
        for (long candidate : candidates) {
            List<Recommendation> closest = knownNeighbors.getOrDefault(candidate, List.of()).stream()
                    .sorted(SCORE_ORDER).limit(neighbors).toList();
            double numerator = 0;
            double denominator = 0;
            for (Recommendation neighbor : closest) {
                numerator += neighbor.score() * weights.get(neighbor.eventId());
                denominator += neighbor.score();
            }
            if (denominator > 0) {
                predictions.add(new Recommendation(candidate, numerator / denominator));
            }
        }
        return predictions.stream().sorted(SCORE_ORDER).toList();
    }

    public List<Recommendation> similarEvents(long eventId, long userId, int maxResults) {
        AnalyzerValidation.requirePositive(eventId);
        AnalyzerValidation.requirePositive(userId);
        validateLimit(maxResults);
        return repository.findUnseenSimilar(eventId, userId, maxResults);
    }

    public List<Recommendation> ratings(Collection<Long> events) {
        if (events.size() > maxResultsLimit) {
            throw new IllegalArgumentException("Too many event identifiers");
        }
        events.forEach(AnalyzerValidation::requirePositive);
        List<Long> unique = events.stream().distinct().sorted().toList();
        Map<Long, Double> ratings = repository.findRatings(unique);
        return unique.stream().map(id -> new Recommendation(id, ratings.getOrDefault(id, 0.0))).toList();
    }

    private void validateLimit(int maxResults) {
        if (maxResults <= 0 || maxResults > maxResultsLimit) {
            throw new IllegalArgumentException("max_results must be between 1 and " + maxResultsLimit);
        }
    }
}
