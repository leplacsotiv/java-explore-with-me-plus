package ru.practicum.ewm.stats.analyzer;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import ru.practicum.ewm.stats.proto.InteractionsCountRequestProto;
import ru.practicum.ewm.stats.proto.RecommendedEventProto;
import ru.practicum.ewm.stats.proto.SimilarEventsRequestProto;
import ru.practicum.ewm.stats.proto.UserPredictionsRequestProto;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RecommendationsGrpcServiceTest {
    private final AnalyzerRepository repository = mock(AnalyzerRepository.class);
    private final RecommendationsGrpcService grpc =
            new RecommendationsGrpcService(new RecommendationService(repository, 20, 10, 1000));

    @Test
    void emptyHistoryCompletesExactlyOnceWithoutMessages() {
        when(repository.findHistory(7L)).thenReturn(List.of());
        var response = new Response();
        grpc.getRecommendationsForUser(UserPredictionsRequestProto.newBuilder().setUserId(7).setMaxResults(5).build(), response);
        assertEquals(List.of(), response.values);
        assertEquals(1, response.completions);
        assertNull(response.error);
    }

    @Test
    void similarEventsStreamPreservesScoresOrderAndCompletes() {
        when(repository.findUnseenSimilar(1L, 7L, 2)).thenReturn(List.of(new Recommendation(4, .9), new Recommendation(3, .8)));
        var response = new Response();
        grpc.getSimilarEvents(SimilarEventsRequestProto.newBuilder().setEventId(1).setUserId(7).setMaxResults(2).build(), response);
        assertEquals(List.of(4L, 3L), response.values.stream().map(RecommendedEventProto::getEventId).toList());
        assertEquals(.9, response.values.getFirst().getScore(), 1e-12);
        assertEquals(1, response.completions);
        assertNull(response.error);
    }

    @Test
    void ratingsStreamIncludesAbsentEventAsZeroAndCompletes() {
        when(repository.findRatings(List.of(2L))).thenReturn(java.util.Map.of());
        var response = new Response();
        grpc.getInteractionsCount(InteractionsCountRequestProto.newBuilder().addEventId(2).build(), response);
        assertEquals(0, response.values.getFirst().getScore());
        assertEquals(1, response.completions);
    }

    @Test
    void invalidInputTerminatesWithInvalidArgumentNotCompletion() {
        var response = new Response();
        grpc.getRecommendationsForUser(UserPredictionsRequestProto.getDefaultInstance(), response);
        assertEquals(Status.Code.INVALID_ARGUMENT, Status.fromThrowable(response.error).getCode());
        assertEquals(0, response.completions);
        assertEquals(List.of(), response.values);
    }

    @Test
    void storageFailureTerminatesWithUnavailable() {
        when(repository.findHistory(7L)).thenThrow(new DataAccessResourceFailureException("offline"));
        var response = new Response();
        grpc.getRecommendationsForUser(UserPredictionsRequestProto.newBuilder().setUserId(7).setMaxResults(5).build(), response);
        assertEquals(Status.Code.UNAVAILABLE, Status.fromThrowable(response.error).getCode());
        assertEquals(0, response.completions);
    }

    private static class Response implements StreamObserver<RecommendedEventProto> {
        private final List<RecommendedEventProto> values = new ArrayList<>();
        private int completions;
        private Throwable error;

        @Override
        public void onNext(RecommendedEventProto value) {
            values.add(value);
        }

        @Override
        public void onError(Throwable throwable) {
            error = throwable;
        }

        @Override
        public void onCompleted() {
            completions++;
        }
    }
}
