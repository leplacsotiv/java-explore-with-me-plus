package ru.practicum.stats.aggregator;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import ru.practicum.ewm.stats.avro.EventSimilarityAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;
import ru.practicum.stats.common.KafkaTopics;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Keeps the prepared output until both its publication and the input offset commit succeed. */
public class AggregationProcessor {
    private final SimilarityCalculator calculator;
    private final Consumer<Long, UserActionAvro> input;
    private final Producer<String, EventSimilarityAvro> output;
    private final String outputTopic;
    private final Duration sendTimeout;
    private PendingBatch pending;

    public AggregationProcessor(SimilarityCalculator calculator, Consumer<Long, UserActionAvro> input,
                                Producer<String, EventSimilarityAvro> output, String outputTopic, Duration sendTimeout) {
        this.calculator = calculator;
        this.input = input;
        this.output = output;
        this.outputTopic = outputTopic;
        this.sendTimeout = sendTimeout;
    }

    public void process(ConsumerRecord<Long, UserActionAvro> record)
            throws InterruptedException, ExecutionException, TimeoutException {
        TopicPartition partition = new TopicPartition(record.topic(), record.partition());
        if (pending == null) {
            pending = new PendingBatch(partition, record.offset(), calculator.apply(record.value()));
        } else if (!pending.partition().equals(partition) || pending.offset() != record.offset()) {
            throw new IllegalStateException("Cannot advance past an unpublished similarity batch");
        }

        for (EventSimilarityAvro update : pending.updates()) {
            // Kafka uses publication time; the payload retains the original action time, including pre-epoch values.
            ProducerRecord<String, EventSimilarityAvro> message = new ProducerRecord<>(outputTopic,
                    update.getEventA() + ":" + update.getEventB(), update);
            message.headers().add(KafkaTopics.SOURCE_OFFSET_HEADER, ByteBuffer.allocate(Long.BYTES)
                    .putLong(pending.offset()).array());
            output.send(message).get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
        }
        input.commitSync(Map.of(partition, new OffsetAndMetadata(record.offset() + 1)), sendTimeout);
        pending = null;
    }

    public void restoreFromBeginning(Collection<TopicPartition> partitions) {
        if (partitions.size() != 1) {
            throw new IllegalStateException("Aggregator requires exactly one assigned action partition");
        }
        TopicPartition partition = partitions.iterator().next();
        if (!Long.valueOf(0).equals(input.beginningOffsets(partitions).get(partition))) {
            throw new IllegalStateException("Complete action history is unavailable: beginning offset must be zero");
        }
        calculator.clear();
        pending = null;
        input.seekToBeginning(partitions);
    }

    private record PendingBatch(TopicPartition partition, long offset, List<EventSimilarityAvro> updates) {
    }
}
