package ru.practicum.stats.collector;

import com.google.protobuf.Empty;
import com.google.protobuf.util.Timestamps;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import net.devh.boot.grpc.server.service.GrpcService;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import ru.practicum.ewm.stats.avro.ActionTypeAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;
import ru.practicum.ewm.stats.proto.UserActionControllerGrpc;
import ru.practicum.ewm.stats.proto.UserActionProto;
import ru.practicum.stats.common.KafkaTopics;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@GrpcService
public class UserActionGrpcController extends UserActionControllerGrpc.UserActionControllerImplBase {
    private final Producer<Long, UserActionAvro> producer;

    public UserActionGrpcController(Producer<Long, UserActionAvro> producer) {
        this.producer = producer;
    }

    @Override
    public void collectUserAction(UserActionProto request, StreamObserver<Empty> response) {
        UserActionAvro action;
        try {
            action = convert(request);
        } catch (IllegalArgumentException exception) {
            response.onError(Status.INVALID_ARGUMENT.withDescription(exception.getMessage()).asRuntimeException());
            return;
        }
        try {
            // Success means Kafka acknowledged this record, not that recommendations are already updated.
            producer.send(new ProducerRecord<>(KafkaTopics.USER_ACTIONS, action.getEventId(), action))
                    .get(5, TimeUnit.SECONDS);
            response.onNext(Empty.getDefaultInstance());
            response.onCompleted();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            response.onError(Status.CANCELLED.withDescription("Publishing interrupted").asRuntimeException());
        } catch (ExecutionException | TimeoutException | RuntimeException exception) {
            response.onError(Status.UNAVAILABLE.withDescription("Kafka did not acknowledge the action")
                    .withCause(exception).asRuntimeException());
        }
    }

    static UserActionAvro convert(UserActionProto request) {
        if (request.getUserId() <= 0 || request.getEventId() <= 0
                || !request.hasTimestamp() || !Timestamps.isValid(request.getTimestamp())) {
            throw new IllegalArgumentException("Positive IDs and a valid timestamp are required");
        }
        ActionTypeAvro type = switch (request.getActionType()) {
            case ACTION_VIEW -> ActionTypeAvro.VIEW;
            case ACTION_REGISTER -> ActionTypeAvro.REGISTER;
            case ACTION_LIKE -> ActionTypeAvro.LIKE;
            case UNRECOGNIZED -> throw new IllegalArgumentException("Unknown action type");
        };
        Instant timestamp = Instant.ofEpochSecond(request.getTimestamp().getSeconds(), request.getTimestamp().getNanos())
                .truncatedTo(ChronoUnit.MILLIS);
        return new UserActionAvro(request.getUserId(), request.getEventId(), type, timestamp);
    }
}
