package ru.practicum.ewm.stats.analyzer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.practicum.ewm.stats.avro.ActionTypeAvro;
import ru.practicum.ewm.stats.avro.EventSimilarityAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;

import java.time.Instant;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class AnalyzerIngestionServiceTest {
    @Mock
    private AnalyzerRepository repository;
    @InjectMocks
    private AnalyzerIngestionService service;

    @ParameterizedTest
    @MethodSource("validActions")
    void mapsActionWeightsBeforePersistence(ActionTypeAvro actionType, double expectedWeight) {
        Instant timestamp = Instant.parse("1969-12-31T23:59:59.999Z");

        service.saveAction(new UserActionAvro(7L, 9L, actionType, timestamp));

        verify(repository).saveInteraction(7L, 9L, expectedWeight, timestamp);
    }

    @ParameterizedTest
    @MethodSource("invalidActions")
    void invalidActionDoesNotReachPersistence(UserActionAvro action) {
        assertThrows(IllegalArgumentException.class, () -> service.saveAction(action));

        verifyNoInteractions(repository);
    }

    @Test
    void canonicalSimilarityAllowsZeroScoreAndInitialOffset() {
        service.saveSimilarity(new EventSimilarityAvro(1L, 2L, 0.0, Instant.EPOCH), 0);

        verify(repository).saveSimilarity(1L, 2L, 0.0, Instant.EPOCH, 0L);
    }

    @ParameterizedTest
    @MethodSource("invalidSimilarities")
    void invalidSimilarityDoesNotReachPersistence(EventSimilarityAvro similarity, long sourceOffset) {
        assertThrows(IllegalArgumentException.class, () -> service.saveSimilarity(similarity, sourceOffset));

        verifyNoInteractions(repository);
    }

    private static Stream<Arguments> validActions() {
        return Stream.of(Arguments.of(ActionTypeAvro.VIEW, 0.4), Arguments.of(ActionTypeAvro.REGISTER, 0.8),
                Arguments.of(ActionTypeAvro.LIKE, 1.0));
    }

    private static Stream<Arguments> invalidActions() {
        return Stream.of(
                Arguments.of((UserActionAvro) null),
                Arguments.of(new UserActionAvro(0L, 2L, ActionTypeAvro.VIEW, Instant.EPOCH)),
                Arguments.of(new UserActionAvro(1L, -2L, ActionTypeAvro.VIEW, Instant.EPOCH)),
                Arguments.of(new UserActionAvro(1L, 2L, null, Instant.EPOCH)),
                Arguments.of(actionWithoutTimestamp()));
    }

    private static Stream<Arguments> invalidSimilarities() {
        return Stream.of(
                Arguments.of(null, 0L),
                Arguments.of(new EventSimilarityAvro(0L, 2L, .5, Instant.EPOCH), 0L),
                Arguments.of(new EventSimilarityAvro(1L, -2L, .5, Instant.EPOCH), 0L),
                Arguments.of(new EventSimilarityAvro(2L, 1L, .5, Instant.EPOCH), 0L),
                Arguments.of(new EventSimilarityAvro(1L, 1L, .5, Instant.EPOCH), 0L),
                Arguments.of(new EventSimilarityAvro(1L, 2L, -.1, Instant.EPOCH), 0L),
                Arguments.of(new EventSimilarityAvro(1L, 2L, 1.1, Instant.EPOCH), 0L),
                Arguments.of(new EventSimilarityAvro(1L, 2L, Double.NaN, Instant.EPOCH), 0L),
                Arguments.of(new EventSimilarityAvro(1L, 2L, Double.POSITIVE_INFINITY, Instant.EPOCH), 0L),
                Arguments.of(similarityWithoutTimestamp(), 0L),
                Arguments.of(new EventSimilarityAvro(1L, 2L, .5, Instant.EPOCH), -1L));
    }

    private static UserActionAvro actionWithoutTimestamp() {
        UserActionAvro action = new UserActionAvro();
        action.setUserId(1L);
        action.setEventId(2L);
        action.setActionType(ActionTypeAvro.VIEW);
        return action;
    }

    private static EventSimilarityAvro similarityWithoutTimestamp() {
        EventSimilarityAvro similarity = new EventSimilarityAvro();
        similarity.setEventA(1L);
        similarity.setEventB(2L);
        similarity.setScore(.5);
        return similarity;
    }
}
