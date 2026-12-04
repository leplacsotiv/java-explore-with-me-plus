package ru.practicum.ewm.stats.analyzer;

import java.time.Instant;

public final class AnalyzerValidation {
    private AnalyzerValidation() {
    }

    public static void requirePositive(long id) {
        if (id <= 0) {
            throw new IllegalArgumentException("Identifiers must be positive");
        }
    }

    public static void validateInteraction(long userId, long eventId, double weight, Instant timestamp) {
        requirePositive(userId);
        requirePositive(eventId);
        if (!Double.isFinite(weight) || weight <= 0 || weight > 1 || timestamp == null) {
            throw new IllegalArgumentException("Invalid interaction weight or timestamp");
        }
    }

    public static void validateSimilarity(long eventA, long eventB, double score, Instant timestamp, long sourceOffset) {
        requirePositive(eventA);
        requirePositive(eventB);
        if (eventA >= eventB || !Double.isFinite(score) || score < 0 || score > 1
                || timestamp == null || sourceOffset < 0) {
            throw new IllegalArgumentException("Invalid canonical similarity or source offset");
        }
    }
}
