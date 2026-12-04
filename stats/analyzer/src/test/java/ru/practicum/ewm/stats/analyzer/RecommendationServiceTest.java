package ru.practicum.ewm.stats.analyzer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RecommendationServiceTest {
    @Mock
    private AnalyzerRepository repository;
    private RecommendationService service;

    @BeforeEach
    void setUp() {
        service = new RecommendationService(repository, 1, 2, 1000);
    }

    @Test
    void noHistoryReturnsNoRecommendations() {
        when(repository.findHistory(7L)).thenReturn(List.of());
        assertTrue(service.recommendations(7, 5).isEmpty());
        verify(repository).findHistory(7L);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void predictsUsingTopNeighborsFromAllHistoryAndExcludesEvenOldInteractions() {
        when(repository.findHistory(7L)).thenReturn(List.of(interaction(1, .4), interaction(2, 1), interaction(3, .8)));
        when(repository.findSimilarities(Set.of(1L))).thenReturn(List.of(
                new Similarity(1, 2, .99), new Similarity(1, 4, .9),
                new Similarity(1, 5, .8), new Similarity(1, 6, .7)));
        when(repository.findNeighbors(List.of(4L, 5L), Set.of(1L, 2L, 3L))).thenReturn(List.of(
                new Similarity(1, 4, .9), new Similarity(2, 4, .8), new Similarity(3, 4, .2),
                new Similarity(1, 5, .8), new Similarity(2, 5, .4), new Similarity(3, 5, .7)));

        List<Recommendation> result = service.recommendations(7, 2);

        assertEquals(List.of(4L, 5L), result.stream().map(Recommendation::eventId).toList());
        assertEquals((.9 * .4 + .8) / 1.7, result.getFirst().score(), 1e-12);
        assertEquals((.8 * .4 + .7 * .8) / 1.5, result.getLast().score(), 1e-12);
        // Exactly three batched reads, independent of the number of candidates.
        verify(repository).findHistory(7L);
        verify(repository).findSimilarities(Set.of(1L));
        verify(repository).findNeighbors(List.of(4L, 5L), Set.of(1L, 2L, 3L));
        verifyNoMoreInteractions(repository);
    }

    @Test
    void candidateAndNeighborTiesUseEventIdAndCandidateOrientationIsSymmetric() {
        service = new RecommendationService(repository, 1, 1, 1000);
        when(repository.findHistory(7L)).thenReturn(List.of(interaction(10, .4), interaction(2, 1)));
        when(repository.findSimilarities(Set.of(10L))).thenReturn(List.of(
                new Similarity(10, 30, .5), new Similarity(10, 20, .5), new Similarity(4, 10, .5)));
        when(repository.findNeighbors(List.of(4L, 20L), Set.of(10L, 2L))).thenReturn(List.of(
                new Similarity(4, 10, .5), new Similarity(2, 4, .5),
                new Similarity(10, 20, .5), new Similarity(2, 20, .5)));

        assertEquals(List.of(new Recommendation(4, 1), new Recommendation(20, 1)), service.recommendations(7, 2));
    }

    @Test
    void duplicateCandidateUsesStrongestRecentSimilarityAndFinalOrderUsesPrediction() {
        service = new RecommendationService(repository, 2, 1, 1000);
        when(repository.findHistory(7L)).thenReturn(List.of(interaction(1, .4), interaction(2, 1)));
        when(repository.findSimilarities(Set.of(1L, 2L))).thenReturn(List.of(
                new Similarity(1, 3, .9), new Similarity(2, 3, .2), new Similarity(2, 4, .8)));
        when(repository.findNeighbors(List.of(3L, 4L), Set.of(1L, 2L))).thenReturn(List.of(
                new Similarity(1, 3, .9), new Similarity(2, 3, .2), new Similarity(2, 4, .8)));

        assertEquals(List.of(new Recommendation(4, 1), new Recommendation(3, .4)), service.recommendations(7, 2));
    }

    @Test
    void ratingsReturnZeroForAbsentEventsAndSumReadIsBatched() {
        when(repository.findRatings(List.of(1L, 2L, 3L))).thenReturn(Map.of(1L, 1.8, 3L, .4));

        assertEquals(List.of(new Recommendation(1, 1.8), new Recommendation(2, 0), new Recommendation(3, .4)),
                service.ratings(List.of(3L, 1L, 2L, 1L)));
        verify(repository).findRatings(List.of(1L, 2L, 3L));
        verifyNoMoreInteractions(repository);
    }

    @Test
    void invalidIdsAndLimitsNeverQueryDatabase() {
        assertThrows(IllegalArgumentException.class, () -> service.recommendations(0, 10));
        assertThrows(IllegalArgumentException.class, () -> service.recommendations(1, 0));
        assertThrows(IllegalArgumentException.class, () -> service.recommendations(1, 1001));
        assertThrows(IllegalArgumentException.class, () -> service.similarEvents(-1, 1, 5));
        assertThrows(IllegalArgumentException.class, () -> service.similarEvents(1, 0, 5));
        assertThrows(IllegalArgumentException.class, () -> service.ratings(List.of(0L)));
        verifyNoInteractions(repository);
    }

    private Interaction interaction(long eventId, double weight) {
        return new Interaction(eventId, weight, Instant.EPOCH);
    }
}
