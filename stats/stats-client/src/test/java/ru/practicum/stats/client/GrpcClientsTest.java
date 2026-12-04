package ru.practicum.stats.client;

import com.google.protobuf.Empty;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import ru.practicum.ewm.stats.proto.ActionTypeProto;
import ru.practicum.ewm.stats.proto.InteractionsCountRequestProto;
import ru.practicum.ewm.stats.proto.RecommendationsControllerGrpc;
import ru.practicum.ewm.stats.proto.RecommendedEventProto;
import ru.practicum.ewm.stats.proto.SimilarEventsRequestProto;
import ru.practicum.ewm.stats.proto.UserActionControllerGrpc;
import ru.practicum.ewm.stats.proto.UserActionProto;
import ru.practicum.ewm.stats.proto.UserPredictionsRequestProto;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Real in-process gRPC calls through generated stubs; the server's business results are fixtures. */
class GrpcClientsTest {
    private final GrpcAnalyzerClient analyzer = new GrpcAnalyzerClient();
    private final GrpcCollectorClient collector = new GrpcCollectorClient();
    private final Dashboard endpoint = new Dashboard();
    private Server server;
    private ManagedChannel channel;
    private UserActionProto receivedAction;
    private boolean hangCollector;

    @BeforeEach
    void startServer() throws Exception {
        String name = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(name).directExecutor().addService(endpoint)
                .addService(new UserActionControllerGrpc.UserActionControllerImplBase() {
                    @Override
                    public void collectUserAction(UserActionProto request, StreamObserver<Empty> observer) {
                        receivedAction = request;
                        if (!hangCollector) {
                            observer.onNext(Empty.getDefaultInstance());
                            observer.onCompleted();
                        }
                    }
                }).build().start();
        channel = InProcessChannelBuilder.forName(name).directExecutor().build();
        ReflectionTestUtils.setField(analyzer, "client", RecommendationsControllerGrpc.newBlockingStub(channel));
        ReflectionTestUtils.setField(collector, "client", UserActionControllerGrpc.newBlockingStub(channel));
    }

    @AfterEach
    void stopServer() throws Exception {
        channel.shutdownNow().awaitTermination(2, TimeUnit.SECONDS);
        server.shutdownNow().awaitTermination(2, TimeUnit.SECONDS);
    }

    @Test
    void drainsCompleteStreamsAndPreservesServerOrder() {
        assertEquals(Optional.of(List.of(new ScoredEvent(31, .9), new ScoredEvent(32, .8))), analyzer.recommendations(7, 2));
        assertEquals(7, endpoint.predictions.getUserId());
        assertEquals(2, endpoint.predictions.getMaxResults());
        assertEquals(Optional.of(List.of(new ScoredEvent(42, .75))), analyzer.similarEvents(1, 7, 3));
        assertEquals(1, endpoint.similar.getEventId());
        assertEquals(7, endpoint.similar.getUserId());
        assertEquals(3, endpoint.similar.getMaxResults());
    }

    @Test
    void ratingsBatchDeduplicatesIdsAndEmptyInputNeedsNoRpc() {
        assertEquals(Optional.of(Map.of()), analyzer.ratings(List.of()));
        assertNull(endpoint.counts);
        assertEquals(Optional.of(Map.of(2L, .5, 3L, .5)), analyzer.ratings(List.of(2L, 3L, 2L)));
        assertEquals(List.of(2L, 3L), endpoint.counts.getEventIdList());
    }

    @Test
    void largeRatingsQueryUsesTwoBatchesWithNoLostScoresAndOneAbsoluteDeadline() {
        List<Long> ids = java.util.stream.LongStream.rangeClosed(1, 1001).boxed().toList();
        Map<Long, Double> ratings = analyzer.ratings(ids).orElseThrow();
        assertEquals(1001, ratings.size());
        assertEquals(.5, ratings.get(1001L));
        assertEquals(List.of(1000, 1), endpoint.countBatches.stream()
                .map(InteractionsCountRequestProto::getEventIdCount).toList());
        assertTrue(endpoint.deadlines.getLast() <= endpoint.deadlines.getFirst(),
                "A later batch must not receive a fresh full deadline");
    }

    @Test
    void emptyStreamIsAnEmptyRecommendationList() {
        endpoint.empty = true;
        assertEquals(Optional.of(List.of()), analyzer.recommendations(7, 2));
    }

    @Test
    void failureAfterOneMessageDoesNotReturnPartialRecommendations() {
        endpoint.fail = true;
        assertEquals(Optional.empty(), analyzer.recommendations(7, 2));
    }

    @Test
    void deadlineTerminatesAStreamThatNeverCompletes() {
        endpoint.hang = true;
        ReflectionTestUtils.setField(analyzer, "deadlineMillis", 50L);
        assertEquals(Optional.empty(), analyzer.recommendations(7, 2));
    }

    @Test
    void collectorSendsIdsActionAndCurrentTimestampThroughGeneratedStub() {
        long before = java.time.Instant.now().getEpochSecond();
        assertTrue(collector.collect(7, 9, ActionType.LIKE));
        assertEquals(7, receivedAction.getUserId());
        assertEquals(9, receivedAction.getEventId());
        assertEquals(ActionTypeProto.ACTION_LIKE, receivedAction.getActionType());
        assertTrue(receivedAction.hasTimestamp());
        assertTrue(receivedAction.getTimestamp().getSeconds() >= before);
        assertTrue(receivedAction.getTimestamp().getSeconds() <= java.time.Instant.now().getEpochSecond());
    }

    @Test
    void collectorDeadlineReturnsUnconfirmedInsteadOfPretendingSuccess() {
        hangCollector = true;
        ReflectionTestUtils.setField(collector, "deadlineMillis", 50L);
        assertFalse(collector.collect(7, 9, ActionType.VIEW));
    }

    @Test
    void failedRatingsBatchDoesNotExposePartialScores() {
        endpoint.fail = true;
        assertEquals(Optional.empty(), analyzer.ratings(List.of(1L, 2L)));
    }

    @Test
    void failedSimilarEventsStreamDoesNotExposePartialResults() {
        endpoint.fail = true;
        assertEquals(Optional.empty(), analyzer.similarEvents(1, 7, 2));
    }

    private static RecommendedEventProto event(long id, double score) {
        return RecommendedEventProto.newBuilder().setEventId(id).setScore(score).build();
    }

    private static class Dashboard extends RecommendationsControllerGrpc.RecommendationsControllerImplBase {
        private UserPredictionsRequestProto predictions;
        private SimilarEventsRequestProto similar;
        private InteractionsCountRequestProto counts;
        private final List<InteractionsCountRequestProto> countBatches = new ArrayList<>();
        private final List<Long> deadlines = new ArrayList<>();
        private boolean hang;
        private boolean fail;
        private boolean empty;

        @Override
        public void getRecommendationsForUser(UserPredictionsRequestProto request, StreamObserver<RecommendedEventProto> response) {
            predictions = request;
            if (hang) {
                return;
            }
            if (!empty) {
                response.onNext(event(31, .9));
                if (fail) {
                    response.onError(Status.UNAVAILABLE.asRuntimeException());
                    return;
                }
                response.onNext(event(32, .8));
            }
            response.onCompleted();
        }

        @Override
        public void getSimilarEvents(SimilarEventsRequestProto request, StreamObserver<RecommendedEventProto> response) {
            similar = request;
            response.onNext(event(42, .75));
            if (fail) {
                response.onError(Status.UNAVAILABLE.asRuntimeException());
            } else {
                response.onCompleted();
            }
        }

        @Override
        public void getInteractionsCount(InteractionsCountRequestProto request, StreamObserver<RecommendedEventProto> response) {
            counts = request;
            countBatches.add(request);
            deadlines.add(io.grpc.Context.current().getDeadline().timeRemaining(TimeUnit.NANOSECONDS));
            request.getEventIdList().forEach(id -> response.onNext(event(id, .5)));
            if (fail) {
                response.onError(Status.UNAVAILABLE.asRuntimeException());
            } else {
                response.onCompleted();
            }
        }
    }
}
