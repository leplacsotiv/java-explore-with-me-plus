package ru.practicum.ewm.stats.analyzer;

import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import net.devh.boot.grpc.server.service.GrpcService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import ru.practicum.ewm.stats.proto.InteractionsCountRequestProto;
import ru.practicum.ewm.stats.proto.RecommendationsControllerGrpc;
import ru.practicum.ewm.stats.proto.RecommendedEventProto;
import ru.practicum.ewm.stats.proto.SimilarEventsRequestProto;
import ru.practicum.ewm.stats.proto.UserPredictionsRequestProto;

import java.util.List;
import java.util.function.Supplier;

@GrpcService
public class RecommendationsGrpcService extends RecommendationsControllerGrpc.RecommendationsControllerImplBase {
    private static final Logger LOG = LoggerFactory.getLogger(RecommendationsGrpcService.class);
    private final RecommendationService service;

    public RecommendationsGrpcService(RecommendationService service) {
        this.service = service;
    }

    @Override
    public void getRecommendationsForUser(UserPredictionsRequestProto request,
                                          StreamObserver<RecommendedEventProto> observer) {
        stream(() -> service.recommendations(request.getUserId(), request.getMaxResults()), observer);
    }

    @Override
    public void getSimilarEvents(SimilarEventsRequestProto request, StreamObserver<RecommendedEventProto> observer) {
        stream(() -> service.similarEvents(request.getEventId(), request.getUserId(), request.getMaxResults()), observer);
    }

    @Override
    public void getInteractionsCount(InteractionsCountRequestProto request,
                                     StreamObserver<RecommendedEventProto> observer) {
        stream(() -> service.ratings(request.getEventIdList()), observer);
    }

    private void stream(Supplier<List<Recommendation>> query, StreamObserver<RecommendedEventProto> observer) {
        try {
            for (Recommendation recommendation : query.get()) {
                if (observer instanceof ServerCallStreamObserver<?> serverObserver && serverObserver.isCancelled()) {
                    return;
                }
                observer.onNext(RecommendedEventProto.newBuilder()
                        .setEventId(recommendation.eventId()).setScore(recommendation.score()).build());
            }
            observer.onCompleted();
        } catch (IllegalArgumentException exception) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription(exception.getMessage()).asRuntimeException());
        } catch (DataAccessException exception) {
            LOG.error("Recommendation database query failed", exception);
            observer.onError(Status.UNAVAILABLE.withDescription("Recommendation storage unavailable").asRuntimeException());
        } catch (RuntimeException exception) {
            LOG.error("Recommendation query failed", exception);
            observer.onError(Status.INTERNAL.withDescription("Recommendation query failed").asRuntimeException());
        }
    }
}
