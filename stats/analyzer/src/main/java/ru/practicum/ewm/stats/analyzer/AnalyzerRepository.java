package ru.practicum.ewm.stats.analyzer;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Repository
public class AnalyzerRepository {
    private final NamedParameterJdbcTemplate jdbc;

    public AnalyzerRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void saveInteraction(long userId, long eventId, double weight, Instant timestamp) {
        requirePositive(userId);
        requirePositive(eventId);
        if (!Double.isFinite(weight) || weight <= 0 || weight > 1 || timestamp == null) {
            throw new IllegalArgumentException("Invalid interaction weight or timestamp");
        }
        jdbc.update("""
                INSERT INTO user_interactions (user_id, event_id, weight, last_interaction)
                VALUES (:user, :event, :weight, :timestamp)
                ON CONFLICT (user_id, event_id) DO UPDATE SET
                    weight = GREATEST(user_interactions.weight, EXCLUDED.weight),
                    last_interaction = GREATEST(user_interactions.last_interaction, EXCLUDED.last_interaction)
                """, Map.of("user", userId, "event", eventId, "weight", weight,
                "timestamp", Timestamp.from(timestamp)));
    }

    @Transactional
    public void saveSimilarity(long eventA, long eventB, double score, Instant timestamp, long sourceOffset) {
        requirePositive(eventA);
        if (eventA >= eventB || !Double.isFinite(score) || score < 0 || score > 1
                || timestamp == null || sourceOffset < 0) {
            throw new IllegalArgumentException("Invalid canonical similarity or source offset");
        }
        jdbc.update("""
                INSERT INTO event_similarities (event_a, event_b, score, action_timestamp, source_offset)
                VALUES (:a, :b, :score, :timestamp, :offset)
                ON CONFLICT (event_a, event_b) DO UPDATE SET
                    score = EXCLUDED.score,
                    action_timestamp = EXCLUDED.action_timestamp,
                    source_offset = EXCLUDED.source_offset
                WHERE EXCLUDED.source_offset >= event_similarities.source_offset
                """, Map.of("a", eventA, "b", eventB, "score", score,
                "timestamp", Timestamp.from(timestamp), "offset", sourceOffset));
    }

    public List<Interaction> findHistory(long userId) {
        return jdbc.query("""
                SELECT event_id, weight, last_interaction FROM user_interactions
                WHERE user_id = :user ORDER BY last_interaction DESC, event_id ASC
                """, Map.of("user", userId), (rs, row) -> new Interaction(rs.getLong("event_id"),
                rs.getDouble("weight"), rs.getTimestamp("last_interaction").toInstant()));
    }

    public List<Similarity> findSimilarities(Collection<Long> events) {
        if (events.isEmpty()) {
            return List.of();
        }
        return jdbc.query("""
                SELECT event_a, event_b, score FROM event_similarities
                WHERE score > 0 AND (event_a IN (:events) OR event_b IN (:events))
                """, Map.of("events", events), (rs, row) -> new Similarity(rs.getLong("event_a"),
                rs.getLong("event_b"), rs.getDouble("score")));
    }

    public List<Similarity> findNeighbors(Collection<Long> candidates, Collection<Long> history) {
        if (candidates.isEmpty() || history.isEmpty()) {
            return List.of();
        }
        return jdbc.query("""
                SELECT event_a, event_b, score FROM event_similarities WHERE score > 0 AND
                ((event_a IN (:candidates) AND event_b IN (:history))
                OR (event_b IN (:candidates) AND event_a IN (:history)))
                """, Map.of("candidates", candidates, "history", history),
                (rs, row) -> new Similarity(rs.getLong("event_a"), rs.getLong("event_b"), rs.getDouble("score")));
    }

    public List<Recommendation> findUnseenSimilar(long eventId, long userId, int limit) {
        return jdbc.query("""
                SELECT CASE WHEN s.event_a = :event THEN s.event_b ELSE s.event_a END AS event_id, s.score
                FROM event_similarities s
                WHERE (s.event_a = :event OR s.event_b = :event) AND s.score > 0
                AND NOT EXISTS (SELECT 1 FROM user_interactions i
                    WHERE i.user_id = :user AND i.event_id =
                    CASE WHEN s.event_a = :event THEN s.event_b ELSE s.event_a END)
                ORDER BY s.score DESC, event_id ASC LIMIT :limit
                """, Map.of("event", eventId, "user", userId, "limit", limit),
                (rs, row) -> new Recommendation(rs.getLong("event_id"), rs.getDouble("score")));
    }

    public Map<Long, Double> findRatings(Collection<Long> events) {
        if (events.isEmpty()) {
            return Map.of();
        }
        Map<Long, Double> ratings = new HashMap<>();
        jdbc.query("""
                SELECT event_id, SUM(weight) AS rating FROM user_interactions
                WHERE event_id IN (:events) GROUP BY event_id
                """, Map.of("events", events), rs -> {
                    ratings.put(rs.getLong("event_id"), rs.getDouble("rating"));
                });
        return ratings;
    }

    static void requirePositive(long id) {
        if (id <= 0) {
            throw new IllegalArgumentException("Identifiers must be positive");
        }
    }
}
