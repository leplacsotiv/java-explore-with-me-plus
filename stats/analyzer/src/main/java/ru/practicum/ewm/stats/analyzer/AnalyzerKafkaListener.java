package ru.practicum.ewm.stats.analyzer;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;
import ru.practicum.ewm.stats.avro.EventSimilarityAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;
import ru.practicum.stats.common.ActionWeights;
import ru.practicum.stats.common.KafkaTopics;

import java.nio.ByteBuffer;

@Component
public class AnalyzerKafkaListener {
    private final AnalyzerRepository repository;

    public AnalyzerKafkaListener(AnalyzerRepository repository) {
        this.repository = repository;
    }

    @KafkaListener(id = "analyzer-actions", topics = KafkaTopics.USER_ACTIONS,
            groupId = "${analyzer.kafka.actions-group:analyzer-actions}",
            containerFactory = "actionsKafkaListenerFactory")
    public void onAction(ConsumerRecord<Long, UserActionAvro> record, Acknowledgment acknowledgment) {
        requireSinglePartition(record.partition());
        UserActionAvro action = record.value();
        if (action == null) {
            throw new IllegalArgumentException("Action tombstones are not supported");
        }
        repository.saveInteraction(action.getUserId(), action.getEventId(),
                ActionWeights.weight(action.getActionType()), action.getTimestamp());
        // The repository proxy has committed its DB transaction before this offset commit.
        acknowledgment.acknowledge();
    }

    @KafkaListener(id = "analyzer-similarity", topics = KafkaTopics.EVENT_SIMILARITY,
            groupId = "${analyzer.kafka.similarity-group:analyzer-similarity}",
            containerFactory = "similarityKafkaListenerFactory")
    public void onSimilarity(ConsumerRecord<String, EventSimilarityAvro> record, Acknowledgment acknowledgment) {
        requireSinglePartition(record.partition());
        Header version = record.headers().lastHeader(KafkaTopics.SOURCE_OFFSET_HEADER);
        if (version == null || version.value() == null || version.value().length != Long.BYTES) {
            throw new IllegalArgumentException("Similarity requires a source-offset header with eight bytes");
        }
        EventSimilarityAvro similarity = record.value();
        if (similarity == null) {
            throw new IllegalArgumentException("Similarity tombstones are not supported");
        }
        repository.saveSimilarity(similarity.getEventA(), similarity.getEventB(), similarity.getScore(),
                similarity.getTimestamp(), ByteBuffer.wrap(version.value()).getLong());
        acknowledgment.acknowledge();
    }

    private void requireSinglePartition(int partition) {
        if (partition != 0) {
            throw new IllegalStateException("Analyzer expects the documented single-partition topics");
        }
    }
}
