package ru.practicum.stats.aggregator;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.RetriableException;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.LongDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import ru.practicum.ewm.stats.avro.EventSimilarityAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;
import ru.practicum.stats.common.AvroSerializer;
import ru.practicum.stats.common.UserActionDeserializer;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

@Component
public class AggregatorLifecycle implements SmartLifecycle, HealthIndicator {
    private static final Logger log = LoggerFactory.getLogger(AggregatorLifecycle.class);
    private final AggregatorProperties properties;
    private volatile boolean running;
    private volatile boolean assigned;
    private volatile String failure;
    private volatile KafkaConsumer<Long, UserActionAvro> consumer;
    private volatile Thread worker;

    public AggregatorLifecycle(AggregatorProperties properties) {
        this.properties = properties;
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        running = true;
        failure = null;
        worker = new Thread(this::run, "similarity-aggregator");
        worker.start();
    }

    private void run() {
        Map<String, Object> inputProperties = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, properties.bootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, properties.groupId(),
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 100,
                ConsumerConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 10000,
                ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_committed");
        Map<String, Object> outputProperties = Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, properties.bootstrapServers(),
                ProducerConfig.ACKS_CONFIG, "all",
                ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true,
                ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 1,
                ProducerConfig.MAX_BLOCK_MS_CONFIG, 5000,
                ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 10000,
                ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 5000);
        try (KafkaConsumer<Long, UserActionAvro> input = new KafkaConsumer<>(inputProperties,
                new LongDeserializer(), new UserActionDeserializer());
             KafkaProducer<String, EventSimilarityAvro> output = new KafkaProducer<>(outputProperties,
                     new StringSerializer(), new AvroSerializer<>())) {
            consumer = input;
            if (input.partitionsFor(properties.actionsTopic()).size() != 1) {
                throw new IllegalStateException("Full-history aggregation requires one action partition");
            }
            AggregationProcessor processor = new AggregationProcessor(new SimilarityCalculator(), input,
                    output, properties.similarityTopic(), properties.sendTimeout());
            input.subscribe(List.of(properties.actionsTopic()), new ConsumerRebalanceListener() {
                @Override
                public void onPartitionsRevoked(Collection<TopicPartition> partitions) {
                    assigned = false;
                }

                @Override
                public void onPartitionsAssigned(Collection<TopicPartition> partitions) {
                    if (!partitions.isEmpty()) {
                        if (input.partitionsFor(properties.actionsTopic()).size() != 1) {
                            throw new IllegalStateException("Action partition count changed; replay would be incomplete");
                        }
                        processor.restoreFromBeginning(partitions);
                        assigned = true;
                        log.info("Reconstructing aggregation state from offset zero for {}", partitions);
                    }
                }
            });
            while (running) {
                for (ConsumerRecord<Long, UserActionAvro> record : input.poll(properties.pollTimeout())) {
                    if (!running) {
                        break;
                    }
                    processWithRetry(processor, record);
                }
            }
        } catch (WakeupException exception) {
            if (running) {
                fail(exception);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            if (running) {
                fail(exception);
            }
        } catch (Exception exception) {
            fail(exception);
        } finally {
            assigned = false;
            running = false;
            consumer = null;
        }
    }

    private void processWithRetry(AggregationProcessor processor, ConsumerRecord<Long, UserActionAvro> record)
            throws InterruptedException, ExecutionException {
        while (running) {
            try {
                processor.process(record);
                failure = null;
                return;
            } catch (ExecutionException exception) {
                if (!(exception.getCause() instanceof RetriableException)) {
                    throw exception;
                }
                publicationFailed(record, exception);
            } catch (RetriableException | TimeoutException exception) {
                publicationFailed(record, exception);
            }
            Thread.sleep(properties.retryBackoff().toMillis());
        }
    }

    private void publicationFailed(ConsumerRecord<Long, UserActionAvro> record, Exception exception) {
        failure = "Pending output for input offset " + record.offset();
        log.warn("Similarity publication has not completed; retaining batch for input offset {}", record.offset(), exception);
    }

    private void fail(Exception exception) {
        failure = exception.getClass().getSimpleName() + ": " + exception.getMessage();
        log.error("Aggregator stopped; failed record is not acknowledged. Health is DOWN until restart", exception);
    }

    @Override
    public synchronized void stop() {
        running = false;
        KafkaConsumer<Long, UserActionAvro> activeConsumer = consumer;
        if (activeConsumer != null) {
            activeConsumer.wakeup();
        }
        Thread activeWorker = worker;
        if (activeWorker != null && activeWorker != Thread.currentThread()) {
            activeWorker.interrupt();
            try {
                activeWorker.join(Duration.ofSeconds(15).toMillis());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public Health health() {
        if (failure != null) {
            return Health.down().withDetail("reason", failure).build();
        }
        return running && assigned ? Health.up().build()
                : Health.down().withDetail("reason", "No action partition assigned").build();
    }
}
