package ru.practicum.stats.client;

import com.google.protobuf.Timestamp;
import io.grpc.StatusRuntimeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.devh.boot.grpc.client.inject.GrpcClient;
import org.springframework.beans.factory.annotation.Value;
import ru.practicum.ewm.stats.proto.ActionTypeProto;
import ru.practicum.ewm.stats.proto.UserActionControllerGrpc;
import ru.practicum.ewm.stats.proto.UserActionProto;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

public class GrpcCollectorClient implements CollectorClient {
    private static final Logger log = LoggerFactory.getLogger(GrpcCollectorClient.class);
    @GrpcClient("collector")
    private UserActionControllerGrpc.UserActionControllerBlockingStub client;
    @Value("${stats.grpc.deadline-ms:2000}")
    private long deadlineMillis = 2000;

    @Override
    public boolean collect(long userId, long eventId, ActionType action) {
        Instant now = Instant.now();
        ActionTypeProto actionType = switch (action) {
            case VIEW -> ActionTypeProto.ACTION_VIEW;
            case REGISTER -> ActionTypeProto.ACTION_REGISTER;
            case LIKE -> ActionTypeProto.ACTION_LIKE;
        };
        UserActionProto request = UserActionProto.newBuilder()
                .setUserId(userId).setEventId(eventId).setActionType(actionType)
                .setTimestamp(Timestamp.newBuilder().setSeconds(now.getEpochSecond()).setNanos(now.getNano()))
                .build();
        try {
            client.withDeadlineAfter(deadlineMillis, TimeUnit.MILLISECONDS).collectUserAction(request);
            return true;
        } catch (StatusRuntimeException exception) {
            log.warn("Collector call failed: {}", exception.getStatus());
            return false;
        }
    }
}
