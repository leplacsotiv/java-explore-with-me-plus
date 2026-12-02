package ru.practicum.stats.aggregator;

import org.junit.jupiter.api.Test;
import ru.practicum.ewm.stats.avro.ActionTypeAvro;
import ru.practicum.ewm.stats.avro.EventSimilarityAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SimilarityCalculatorTest {
    private final SimilarityCalculator calculator = new SimilarityCalculator();

    @Test
    void maximumWeightAndDescriptiveSetFormulaMatchHandCalculation() {
        calculator.apply(action(1, 10, ActionTypeAvro.VIEW));
        calculator.apply(action(1, 20, ActionTypeAvro.REGISTER));
        calculator.apply(action(2, 10, ActionTypeAvro.LIKE));
        List<EventSimilarityAvro> updates = calculator.apply(action(2, 20, ActionTypeAvro.VIEW));

        assertEquals(0.8 / Math.sqrt(1.4 * 1.2), calculator.score(10, 20), 1e-12);
        assertEquals(calculator.score(10, 20), calculator.score(20, 10), 1e-12);
        assertEquals(1, updates.size());
        assertEquals(10, updates.getFirst().getEventA());
        assertEquals(20, updates.getFirst().getEventB());
        assertEquals(Instant.ofEpochMilli(1234), updates.getFirst().getTimestamp());
    }

    @Test
    void denominatorChangesEvenWhenNoMinimumChanges() {
        calculator.apply(action(1, 10, ActionTypeAvro.REGISTER));
        calculator.apply(action(1, 20, ActionTypeAvro.VIEW));
        double before = calculator.score(10, 20);

        List<EventSimilarityAvro> updates = calculator.apply(action(1, 10, ActionTypeAvro.LIKE));

        assertEquals(1, updates.size());
        assertEquals(0.4 / Math.sqrt(1.0 * 0.4), updates.getFirst().getScore(), 1e-12);
        assertTrue(calculator.score(10, 20) < before);
    }

    @Test
    void newUserChangesDenominatorOfPairsOutsideTheirOwnHistory() {
        calculator.apply(action(1, 10, ActionTypeAvro.VIEW));
        calculator.apply(action(1, 20, ActionTypeAvro.VIEW));

        List<EventSimilarityAvro> updates = calculator.apply(action(2, 10, ActionTypeAvro.LIKE));

        assertEquals(1, updates.size());
        assertEquals(0.4 / Math.sqrt(1.4 * 0.4), updates.getFirst().getScore(), 1e-12);
    }

    @Test
    void duplicateOrWeakerActionProducesNoUpdates() {
        calculator.apply(action(1, 10, ActionTypeAvro.LIKE));
        calculator.apply(action(1, 20, ActionTypeAvro.LIKE));

        assertTrue(calculator.apply(action(1, 10, ActionTypeAvro.LIKE)).isEmpty());
        assertTrue(calculator.apply(action(1, 10, ActionTypeAvro.VIEW)).isEmpty());
        assertTrue(calculator.apply(action(1, 10, ActionTypeAvro.REGISTER)).isEmpty());
        assertEquals(1.0, calculator.score(10, 20), 1e-12);
    }

    @Test
    void unrelatedEventsHaveExplicitZeroScoreAndMissingEventsCannotDivideByZero() {
        assertEquals(0, calculator.score(10, 20));
        calculator.apply(action(1, 10, ActionTypeAvro.VIEW));
        List<EventSimilarityAvro> updates = calculator.apply(action(2, 20, ActionTypeAvro.VIEW));

        assertEquals(1, updates.size());
        assertEquals(0, updates.getFirst().getScore());
        assertEquals(0, calculator.score(10, 999));
        assertEquals(0, calculator.score(10, 10));
    }

    @Test
    void replayAfterClearRestoresIdenticalState() {
        List<UserActionAvro> history = List.of(action(1, 10, ActionTypeAvro.VIEW),
                action(1, 20, ActionTypeAvro.REGISTER), action(2, 10, ActionTypeAvro.LIKE),
                action(2, 20, ActionTypeAvro.VIEW));
        history.forEach(calculator::apply);
        double before = calculator.score(10, 20);
        calculator.clear();
        assertEquals(0, calculator.score(10, 20));
        history.forEach(calculator::apply);
        assertEquals(before, calculator.score(10, 20));
    }

    @Test
    void incrementalOutputMatchesIndependentFullRecomputationAfterEveryRandomAction() {
        Random random = new Random(514106);
        Map<Long, Map<Long, Double>> expectedWeights = new HashMap<>();
        Set<Long> knownEvents = new HashSet<>();
        Map<String, Double> published = new HashMap<>();
        ActionTypeAvro[] types = ActionTypeAvro.values();
        for (int step = 0; step < 1000; step++) {
            long user = random.nextInt(20) + 1;
            long event = random.nextInt(15) + 1;
            ActionTypeAvro type = types[random.nextInt(types.length)];
            double weight = switch (type) {
                case VIEW -> 0.4;
                case REGISTER -> 0.8;
                case LIKE -> 1.0;
            };
            expectedWeights.computeIfAbsent(user, ignored -> new HashMap<>()).merge(event, weight, Math::max);
            knownEvents.add(event);
            List<EventSimilarityAvro> updates = calculator.apply(action(user, event, type));
            Set<String> batchKeys = new HashSet<>();
            for (EventSimilarityAvro update : updates) {
                assertTrue(update.getEventA() < update.getEventB());
                String key = update.getEventA() + ":" + update.getEventB();
                assertTrue(batchKeys.add(key), "Duplicate pair in one batch");
                published.put(key, update.getScore());
            }
            for (long first : knownEvents) {
                for (long second : knownEvents) {
                    if (first < second) {
                        double firstSum = 0;
                        double secondSum = 0;
                        double minSum = 0;
                        for (Map<Long, Double> history : expectedWeights.values()) {
                            double firstWeight = history.getOrDefault(first, 0.0);
                            double secondWeight = history.getOrDefault(second, 0.0);
                            firstSum += firstWeight;
                            secondSum += secondWeight;
                            minSum += Math.min(firstWeight, secondWeight);
                        }
                        double fullScore = minSum / Math.sqrt(firstSum * secondSum);
                        assertEquals(fullScore, calculator.score(first, second), 1e-12);
                        assertEquals(fullScore, published.get(first + ":" + second), 1e-12,
                                "Every stale denominator must be republished");
                    }
                }
            }
        }
    }

    static UserActionAvro action(long user, long event, ActionTypeAvro type) {
        return UserActionAvro.newBuilder().setUserId(user).setEventId(event).setActionType(type)
                .setTimestamp(Instant.ofEpochMilli(1234)).build();
    }

    @Test
    void floatingPointAccumulationCannotPublishSimilarityAboveOne() {
        Random random = new Random(44);
        for (int scenario = 0; scenario < 100; scenario++) {
            calculator.clear();
            for (int step = 0; step < 500; step++) {
                calculator.apply(action(random.nextInt(30) + 1, random.nextInt(2) + 1,
                        ActionTypeAvro.values()[random.nextInt(3)]));
            }
            for (int user = 1; user <= 30; user++) {
                calculator.apply(action(user, 1, ActionTypeAvro.LIKE));
                calculator.apply(action(user, 2, ActionTypeAvro.LIKE));
            }
            assertTrue(calculator.score(1, 2) <= 1,
                    "Identical weights cannot exceed one despite incremental floating-point rounding");
            assertEquals(1, calculator.score(1, 2), 1e-12);
        }
    }
}
