package ru.practicum.stats.aggregator;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import ru.practicum.ewm.stats.avro.ActionTypeAvro;
import ru.practicum.ewm.stats.avro.EventSimilarityAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;
import ru.practicum.stats.common.KafkaTopics;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static ru.practicum.stats.aggregator.SimilarityCalculatorTest.action;

class AggregationProcessorTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(1);
    private static final TopicPartition PARTITION = new TopicPartition("actions", 0);
    private Consumer<Long, UserActionAvro> input;
    private Producer<String, EventSimilarityAvro> output;
    private SimilarityCalculator calculator;
    private AggregationProcessor processor;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        input = mock(Consumer.class);
        output = mock(Producer.class);
        calculator = new SimilarityCalculator();
        processor = new AggregationProcessor(calculator, input, output, "similarities", TIMEOUT);
    }

    @Test
    @SuppressWarnings("unchecked")
    void preEpochActionKeepsPayloadTimeWithoutSettingKafkaRecordTime() throws Exception {
        Instant originalTime = Instant.parse("1969-12-31T23:59:59.999Z");
        when(output.send(any())).thenAnswer(invocation -> {
            ProducerRecord<String, EventSimilarityAvro> message = invocation.getArgument(0);
            assertNull(message.timestamp(), "The producer must assign publication time to the Kafka record");
            assertEquals(originalTime, message.value().getTimestamp());
            return CompletableFuture.completedFuture(null);
        });

        processor.process(record(7, new UserActionAvro(1L, 10L, ActionTypeAvro.VIEW, originalTime)));
        processor.process(record(8, new UserActionAvro(1L, 20L, ActionTypeAvro.VIEW, originalTime)));

        ArgumentCaptor<ProducerRecord<String, EventSimilarityAvro>> messages = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(output).send(messages.capture());
        assertEquals("10:20", messages.getValue().key());
        assertEquals(1, messages.getValue().value().getScore());
        verify(input).commitSync(Map.of(PARTITION, new OffsetAndMetadata(9)), TIMEOUT);
    }

    @Test
    @SuppressWarnings("unchecked")
    void failedPublicationRetainsPreparedUpdateInsteadOfLosingItAsDuplicate() throws Exception {
        calculator.apply(action(1, 10, ActionTypeAvro.VIEW));
        ConsumerRecord<Long, UserActionAvro> record = record(7, action(1, 20, ActionTypeAvro.VIEW));
        when(output.send(any())).thenReturn(failedSend(), CompletableFuture.completedFuture(null));

        assertThrows(ExecutionException.class, () -> processor.process(record));
        verifyNoInteractions(input);
        processor.process(record);

        ArgumentCaptor<ProducerRecord<String, EventSimilarityAvro>> messages = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(output, times(2)).send(messages.capture());
        assertEquals(messages.getAllValues().getFirst().value(), messages.getAllValues().getLast().value());
        assertEquals(1, messages.getValue().value().getScore());
        assertEquals(7, ByteBuffer.wrap(messages.getValue().headers()
                .lastHeader(KafkaTopics.SOURCE_OFFSET_HEADER).value()).getLong());
        verify(input).commitSync(Map.of(PARTITION, new OffsetAndMetadata(8)), TIMEOUT);
    }

    @Test
    @SuppressWarnings("unchecked")
    void partialPublicationRetriesEntireBatchAndCommitsOnlyAfterAllAcknowledgements() throws Exception {
        calculator.apply(action(1, 10, ActionTypeAvro.VIEW));
        calculator.apply(action(1, 20, ActionTypeAvro.VIEW));
        ConsumerRecord<Long, UserActionAvro> record = record(10, action(1, 30, ActionTypeAvro.VIEW));
        when(output.send(any())).thenReturn(CompletableFuture.completedFuture(null), failedSend(),
                CompletableFuture.completedFuture(null), CompletableFuture.completedFuture(null));

        assertThrows(ExecutionException.class, () -> processor.process(record));
        verifyNoInteractions(input);
        processor.process(record);

        ArgumentCaptor<ProducerRecord<String, EventSimilarityAvro>> messages = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(output, times(4)).send(messages.capture());
        List<String> keys = messages.getAllValues().stream().map(ProducerRecord::key).toList();
        assertEquals(List.of("10:30", "20:30", "10:30", "20:30"), keys);
        verify(input).commitSync(Map.of(PARTITION, new OffsetAndMetadata(11)), TIMEOUT);
    }

    @Test
    void pendingBatchPreventsAdvancingToTheNextInputRecord() {
        calculator.apply(action(1, 10, ActionTypeAvro.VIEW));
        when(output.send(any())).thenReturn(failedSend());
        assertThrows(ExecutionException.class,
                () -> processor.process(record(7, action(1, 20, ActionTypeAvro.VIEW))));

        assertThrows(IllegalStateException.class,
                () -> processor.process(record(8, action(1, 30, ActionTypeAvro.VIEW))));

        verify(output).send(any());
        verifyNoInteractions(input);
        assertEquals(0, calculator.score(20, 30));
    }

    @Test
    void offsetFailureDoesNotDiscardPreparedOutput() throws Exception {
        calculator.apply(action(1, 10, ActionTypeAvro.VIEW));
        when(output.send(any())).thenReturn(CompletableFuture.completedFuture(null));
        doThrow(new org.apache.kafka.common.errors.TimeoutException("commit timed out"))
                .doNothing().when(input).commitSync(Map.of(PARTITION, new OffsetAndMetadata(8)), TIMEOUT);
        ConsumerRecord<Long, UserActionAvro> record = record(7, action(1, 20, ActionTypeAvro.VIEW));

        assertThrows(org.apache.kafka.common.errors.TimeoutException.class, () -> processor.process(record));
        processor.process(record);

        verify(output, times(2)).send(any());
        verify(input, times(2)).commitSync(Map.of(PARTITION, new OffsetAndMetadata(8)), TIMEOUT);
    }

    @Test
    void poisonRecordIsNotSkippedOrAcknowledged() {
        assertThrows(NullPointerException.class, () -> processor.process(record(7, null)));

        verifyNoInteractions(input, output);
    }

    @Test
    void unchangedMaximumNeedsNoPublicationButItsOffsetIsAcknowledged() throws Exception {
        calculator.apply(action(1, 10, ActionTypeAvro.LIKE));
        calculator.apply(action(1, 20, ActionTypeAvro.VIEW));

        processor.process(record(7, action(1, 10, ActionTypeAvro.REGISTER)));

        verifyNoInteractions(output);
        verify(input).commitSync(Map.of(PARTITION, new OffsetAndMetadata(8)), TIMEOUT);
    }

    @Test
    void assignmentAlwaysClearsMapsAndReplaysEvenWithCommittedOffsets() {
        calculator.apply(action(1, 10, ActionTypeAvro.LIKE));
        calculator.apply(action(1, 20, ActionTypeAvro.LIKE));
        when(input.beginningOffsets(List.of(PARTITION))).thenReturn(Map.of(PARTITION, 0L));

        processor.restoreFromBeginning(List.of(PARTITION));

        assertEquals(0, calculator.score(10, 20));
        verify(input).seekToBeginning(List.of(PARTITION));
        verify(input, never()).committed(any(java.util.Set.class));
    }

    @Test
    void truncatedHistoryFailsInsteadOfSilentlyBuildingIncorrectAggregates() {
        when(input.beginningOffsets(List.of(PARTITION))).thenReturn(Map.of(PARTITION, 10L));

        assertThrows(IllegalStateException.class, () -> processor.restoreFromBeginning(List.of(PARTITION)));

        verify(input, never()).seekToBeginning(any());
    }

    @Test
    void multiplePartitionsAreRejectedBeforeProcessing() {
        assertThrows(IllegalStateException.class,
                () -> processor.restoreFromBeginning(List.of(PARTITION, new TopicPartition("actions", 1))));

        verifyNoInteractions(input);
    }

    private ConsumerRecord<Long, UserActionAvro> record(long offset, UserActionAvro action) {
        return new ConsumerRecord<>("actions", 0, offset, 1L, action);
    }

    private CompletableFuture<RecordMetadata> failedSend() {
        return CompletableFuture.failedFuture(new org.apache.kafka.common.errors.TimeoutException("broker unavailable"));
    }
}
