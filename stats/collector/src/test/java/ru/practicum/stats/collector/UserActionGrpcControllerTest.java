package ru.practicum.stats.collector;

import com.google.protobuf.Empty;
import com.google.protobuf.Timestamp;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import ru.practicum.ewm.stats.avro.ActionTypeAvro;
import ru.practicum.ewm.stats.avro.EventSimilarityAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;
import ru.practicum.ewm.stats.proto.ActionTypeProto;
import ru.practicum.ewm.stats.proto.UserActionProto;
import ru.practicum.stats.common.AvroSerializer;
import ru.practicum.stats.common.EventSimilarityDeserializer;
import ru.practicum.stats.common.KafkaTopics;
import ru.practicum.stats.common.UserActionDeserializer;

import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UserActionGrpcControllerTest {
    private Producer<Long, UserActionAvro> producer;
    private StreamObserver<Empty> response;
    private UserActionGrpcController controller;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        producer = mock(Producer.class);
        response = mock(StreamObserver.class);
        controller = new UserActionGrpcController(producer);
    }

    @Test
    @SuppressWarnings("unchecked")
    void successWaitsForBrokerAcknowledgmentAndUsesLongEventKey() throws Exception {
        CompletableFuture<RecordMetadata> acknowledged = new CompletableFuture<>();
        when(producer.send(any())).thenReturn(acknowledged);
        Thread worker = Thread.ofVirtual().start(() -> controller.collectUserAction(request().build(), response));
        try {
            verify(producer, timeout(1000)).send(any());
            verifyNoInteractions(response);
            acknowledged.complete(null);
            worker.join(1000);
            assertFalse(worker.isAlive());
            verify(response).onNext(Empty.getDefaultInstance());
            verify(response).onCompleted();
            verify(response, never()).onError(any());
            ArgumentCaptor<ProducerRecord<Long, UserActionAvro>> record = ArgumentCaptor.forClass(ProducerRecord.class);
            verify(producer).send(record.capture());
            assertEquals(KafkaTopics.USER_ACTIONS, record.getValue().topic());
            assertEquals(2L, record.getValue().key());
            assertEquals(ActionTypeAvro.REGISTER, record.getValue().value().getActionType());
        } finally {
            worker.interrupt();
            worker.join(1000);
        }
    }

    @Test
    void brokerFailureReturnsUnavailableWithoutSuccessfulResponse() {
        when(producer.send(any())).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker offline")));
        controller.collectUserAction(request().build(), response);
        ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
        verify(response).onError(error.capture());
        assertEquals(Status.Code.UNAVAILABLE, Status.fromThrowable(error.getValue()).getCode());
        verify(response, never()).onNext(any());
        verify(response, never()).onCompleted();
    }

    @Test
    @SuppressWarnings("unchecked")
    void brokerTimeoutReturnsUnavailableWithoutSuccess() throws Exception {
        java.util.concurrent.Future<RecordMetadata> future = mock(java.util.concurrent.Future.class);
        when(producer.send(any())).thenReturn(future);
        when(future.get(5, TimeUnit.SECONDS)).thenThrow(new java.util.concurrent.TimeoutException("uncertain delivery"));
        controller.collectUserAction(request().build(), response);
        ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
        verify(response).onError(error.capture());
        assertEquals(Status.Code.UNAVAILABLE, Status.fromThrowable(error.getValue()).getCode());
        verify(response, never()).onNext(any());
        verify(response, never()).onCompleted();
    }

    @Test
    void invalidIdentifiersTimestampAndEnumNeverReachKafka() {
        for (UserActionProto invalid : java.util.List.of(
                request().setUserId(0).build(), request().setEventId(-1).build(), request().clearTimestamp().build(),
                request().setTimestamp(Timestamp.newBuilder().setNanos(-1)).build(),
                request().setTimestamp(Timestamp.newBuilder().setSeconds(253402300800L)).build(),
                request().setActionTypeValue(99).build())) {
            clearInvocations(response);
            controller.collectUserAction(invalid, response);
            ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
            verify(response).onError(error.capture());
            assertEquals(Status.Code.INVALID_ARGUMENT, Status.fromThrowable(error.getValue()).getCode());
            verify(response, never()).onNext(any());
            verify(response, never()).onCompleted();
        }
        verifyNoInteractions(producer);
    }

    @Test
    void everyEnumAndMillisecondTimestampSurviveRealAvroBinaryRoundTrip() {
        for (ActionTypeProto type : java.util.List.of(ActionTypeProto.ACTION_VIEW, ActionTypeProto.ACTION_REGISTER,
                ActionTypeProto.ACTION_LIKE)) {
            UserActionAvro converted = UserActionGrpcController.convert(request().setActionType(type).build());
            byte[] binary = new AvroSerializer<UserActionAvro>().serialize(KafkaTopics.USER_ACTIONS, converted);
            UserActionAvro decoded = new UserActionDeserializer().deserialize(KafkaTopics.USER_ACTIONS, binary);
            assertEquals(converted, decoded);
            assertEquals(Instant.ofEpochSecond(1700000000L, 123000000), decoded.getTimestamp());
            assertEquals(type.getNumber(), decoded.getActionType().ordinal());
        }
        var similarity = new EventSimilarityAvro(1L, 2L, .75, Instant.ofEpochMilli(123456789));
        byte[] binary = new AvroSerializer<EventSimilarityAvro>().serialize(KafkaTopics.EVENT_SIMILARITY, similarity);
        assertEquals(similarity, new EventSimilarityDeserializer().deserialize(KafkaTopics.EVENT_SIMILARITY, binary));
    }

    private UserActionProto.Builder request() {
        return UserActionProto.newBuilder().setUserId(1).setEventId(2).setActionType(ActionTypeProto.ACTION_REGISTER)
                .setTimestamp(Timestamp.newBuilder().setSeconds(1700000000L).setNanos(123456789));
    }
}
