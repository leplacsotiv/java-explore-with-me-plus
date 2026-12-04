package ru.practicum.stats.client;

import io.grpc.StatusRuntimeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.devh.boot.grpc.client.inject.GrpcClient;
import org.springframework.beans.factory.annotation.Value;
import ru.practicum.ewm.stats.proto.InteractionsCountRequestProto;
import ru.practicum.ewm.stats.proto.RecommendationsControllerGrpc;
import ru.practicum.ewm.stats.proto.RecommendedEventProto;
import ru.practicum.ewm.stats.proto.SimilarEventsRequestProto;
import ru.practicum.ewm.stats.proto.UserPredictionsRequestProto;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.concurrent.TimeUnit;

public class GrpcAnalyzerClient implements AnalyzerClient {
    private static final Logger log = LoggerFactory.getLogger(GrpcAnalyzerClient.class);
    private static final int RATINGS_BATCH_SIZE = 1000;
    @GrpcClient("analyzer")
    private RecommendationsControllerGrpc.RecommendationsControllerBlockingStub client;
    @Value("${stats.grpc.deadline-ms:2000}")
    private long deadlineMillis = 2000;

    @Override
    public Optional<Map<Long, Double>> ratings(List<Long> eventIds) {
        return available(() -> loadRatings(eventIds));
    }

    private Map<Long, Double> loadRatings(List<Long> eventIds) {
        if (eventIds.isEmpty()) {
            return Map.of();
        }
        List<Long> uniqueIds = eventIds.stream().distinct().toList();
        // One absolute deadline bounds the complete operation, including every chunk.
        var call = stub();
        Map<Long, Double> result = new LinkedHashMap<>();
        for (int from = 0; from < uniqueIds.size(); from += RATINGS_BATCH_SIZE) {
            var request = InteractionsCountRequestProto.newBuilder()
                    .addAllEventId(uniqueIds.subList(from, Math.min(from + RATINGS_BATCH_SIZE, uniqueIds.size()))).build();
            call.getInteractionsCount(request).forEachRemaining(item -> result.put(item.getEventId(), item.getScore()));
        }
        return result;
    }

    @Override
    public Optional<List<ScoredEvent>> recommendations(long userId, int maxResults) {
        return available(() -> drain(stub().getRecommendationsForUser(UserPredictionsRequestProto.newBuilder()
                .setUserId(userId).setMaxResults(maxResults).build())));
    }

    @Override
    public Optional<List<ScoredEvent>> similarEvents(long eventId, long userId, int maxResults) {
        return available(() -> drain(stub().getSimilarEvents(SimilarEventsRequestProto.newBuilder()
                .setEventId(eventId).setUserId(userId).setMaxResults(maxResults).build())));
    }

    private RecommendationsControllerGrpc.RecommendationsControllerBlockingStub stub() {
        return client.withDeadlineAfter(deadlineMillis, TimeUnit.MILLISECONDS);
    }

    private List<ScoredEvent> drain(Iterator<RecommendedEventProto> iterator) {
        List<ScoredEvent> result = new ArrayList<>();
        iterator.forEachRemaining(item -> result.add(new ScoredEvent(item.getEventId(), item.getScore())));
        return List.copyOf(result);
    }

    private <T> Optional<T> available(Supplier<T> operation) {
        try {
            return Optional.of(operation.get());
        } catch (StatusRuntimeException exception) {
            log.warn("Analyzer call failed: {}", exception.getStatus());
            return Optional.empty();
        }
    }
}
