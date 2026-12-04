package ru.practicum.ewm.stats.analyzer;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;
import ru.practicum.ewm.stats.avro.EventSimilarityAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;
import ru.practicum.stats.common.KafkaTopics;

import java.nio.ByteBuffer;

@Component
public class AnalyzerKafkaListener {
    private final AnalyzerIngestionService ingestionService;

    public AnalyzerKafkaListener(AnalyzerIngestionService ingestionService) {
        this.ingestionService = ingestionService;
    }

    @KafkaListener(id = "analyzer-actions", topics = "${analyzer.kafka.actions-topic}",
            groupId = "${analyzer.kafka.actions-group:analyzer-actions}",
            containerFactory = "actionsKafkaListenerFactory")
    public void onAction(ConsumerRecord<Long, UserActionAvro> record, Acknowledgment acknowledgment) {
        requireSinglePartition(record.partition());
        ingestionService.saveAction(record.value());
        // The service returns after the repository proxy commits its DB transaction.
        acknowledgment.acknowledge();
    }

    @KafkaListener(id = "analyzer-similarity", topics = "${analyzer.kafka.similarity-topic}",
            groupId = "${analyzer.kafka.similarity-group:analyzer-similarity}",
            containerFactory = "similarityKafkaListenerFactory")
    public void onSimilarity(ConsumerRecord<String, EventSimilarityAvro> record, Acknowledgment acknowledgment) {
        requireSinglePartition(record.partition());
        Header version = record.headers().lastHeader(KafkaTopics.SOURCE_OFFSET_HEADER);
        if (version == null || version.value() == null || version.value().length != Long.BYTES) {
            throw new IllegalArgumentException("Similarity requires a source-offset header with eight bytes");
        }
        ingestionService.saveSimilarity(record.value(), ByteBuffer.wrap(version.value()).getLong());
        acknowledgment.acknowledge();
    }

    private void requireSinglePartition(int partition) {
        if (partition != 0) {
            throw new IllegalStateException("Analyzer expects the documented single-partition topics");
        }
    }
}
