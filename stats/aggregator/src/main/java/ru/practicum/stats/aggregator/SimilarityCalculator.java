package ru.practicum.stats.aggregator;

import ru.practicum.ewm.stats.avro.EventSimilarityAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;
import ru.practicum.stats.common.ActionWeights;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Single-threaded incremental state, reconstructed from the complete actions log after assignment. */
public class SimilarityCalculator {
    private final Map<Long, Map<Long, Double>> userWeights = new HashMap<>();
    private final Map<Long, Double> eventSums = new TreeMap<>();
    private final Map<EventPair, Double> pairMinSums = new HashMap<>();

    public List<EventSimilarityAvro> apply(UserActionAvro action) {
        Objects.requireNonNull(action, "Null action cannot be aggregated");
        Objects.requireNonNull(action.getTimestamp(), "Action timestamp is required");
        if (action.getUserId() <= 0 || action.getEventId() <= 0) {
            throw new IllegalArgumentException("Action identifiers must be positive");
        }
        double newWeight = ActionWeights.weight(Objects.requireNonNull(action.getActionType()));
        long changedEvent = action.getEventId();
        Map<Long, Double> weights = userWeights.computeIfAbsent(action.getUserId(), ignored -> new HashMap<>());
        double oldWeight = weights.getOrDefault(changedEvent, 0.0);
        if (newWeight <= oldWeight) {
            return List.of();
        }

        eventSums.merge(changedEvent, newWeight - oldWeight, Double::sum);
        for (Map.Entry<Long, Double> other : weights.entrySet()) {
            if (other.getKey() != changedEvent) {
                double delta = Math.min(newWeight, other.getValue()) - Math.min(oldWeight, other.getValue());
                pairMinSums.merge(EventPair.of(changedEvent, other.getKey()), delta, Double::sum);
            }
        }
        weights.put(changedEvent, newWeight);

        List<EventSimilarityAvro> updates = new ArrayList<>();
        // Every pair touching the changed event needs a new denominator, even if its minimum sum did not change.
        for (long otherEvent : eventSums.keySet()) {
            if (otherEvent != changedEvent) {
                EventPair pair = EventPair.of(changedEvent, otherEvent);
                updates.add(EventSimilarityAvro.newBuilder()
                        .setEventA(pair.first()).setEventB(pair.second())
                        .setScore(score(pair.first(), pair.second()))
                        .setTimestamp(action.getTimestamp()).build());
            }
        }
        return List.copyOf(updates);
    }

    public double score(long eventA, long eventB) {
        if (eventA == eventB) {
            return 0;
        }
        double denominator = Math.sqrt(eventSums.getOrDefault(eventA, 0.0) * eventSums.getOrDefault(eventB, 0.0));
        if (denominator == 0) {
            return 0;
        }
        // Incremental double sums can overshoot one by a few ulps for identical vectors.
        return Math.clamp(pairMinSums.getOrDefault(EventPair.of(eventA, eventB), 0.0) / denominator, 0.0, 1.0);
    }

    public void clear() {
        userWeights.clear();
        eventSums.clear();
        pairMinSums.clear();
    }

    private record EventPair(long first, long second) {
        private static EventPair of(long first, long second) {
            return first < second ? new EventPair(first, second) : new EventPair(second, first);
        }
    }
}
