package ru.practicum.ewm.stats.analyzer;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.kafka.support.Acknowledgment;
import ru.practicum.ewm.stats.avro.ActionTypeAvro;
import ru.practicum.ewm.stats.avro.EventSimilarityAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;
import ru.practicum.stats.common.KafkaTopics;

import java.nio.ByteBuffer;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class AnalyzerKafkaListenerTest {
    @Mock
    private AnalyzerRepository repository;
    @Mock
    private Acknowledgment acknowledgment;
    private AnalyzerKafkaListener listener;

    @BeforeEach
    void setUp() {
        listener = new AnalyzerKafkaListener(new AnalyzerIngestionService(repository));
    }

    @Test
    void actionAcknowledgmentFollowsSuccessfulPersistence() {
        listener.onAction(actionRecord(), acknowledgment);

        var order = inOrder(repository, acknowledgment);
        order.verify(repository).saveInteraction(1L, 2L, 1.0, Instant.EPOCH);
        order.verify(acknowledgment).acknowledge();
    }

    @Test
    void persistenceFailureDoesNotCommitKafkaOffset() {
        doThrow(new DataAccessResourceFailureException("database offline"))
                .when(repository).saveInteraction(1L, 2L, 1.0, Instant.EPOCH);

        assertThrows(DataAccessResourceFailureException.class, () -> listener.onAction(actionRecord(), acknowledgment));
        verifyNoInteractions(acknowledgment);
    }

    @Test
    void invalidActionNeverReachesRepositoryOrAcknowledgesOffset() {
        var record = actionRecord();
        record.value().setUserId(0L);

        assertThrows(IllegalArgumentException.class, () -> listener.onAction(record, acknowledgment));

        verifyNoInteractions(repository, acknowledgment);
    }

    @Test
    void similarityUsesSourceOffsetHeaderRatherThanSimilarityTopicOffset() {
        var record = similarityRecord();
        record.headers().add(KafkaTopics.SOURCE_OFFSET_HEADER, ByteBuffer.allocate(8).putLong(300L).array());

        listener.onSimilarity(record, acknowledgment);

        var order = inOrder(repository, acknowledgment);
        order.verify(repository).saveSimilarity(1L, 2L, .8, Instant.EPOCH, 300L);
        order.verify(acknowledgment).acknowledge();
    }

    @Test
    void invalidSimilarityNeverReachesRepositoryOrAcknowledgesOffset() {
        var record = similarityRecord();
        record.headers().add(KafkaTopics.SOURCE_OFFSET_HEADER, ByteBuffer.allocate(8).putLong(300L).array());
        record.value().setScore(Double.NaN);

        assertThrows(IllegalArgumentException.class, () -> listener.onSimilarity(record, acknowledgment));

        verifyNoInteractions(repository, acknowledgment);
    }

    @Test
    void similarityPersistenceFailureDoesNotCommitKafkaOffset() {
        var record = similarityRecord();
        record.headers().add(KafkaTopics.SOURCE_OFFSET_HEADER, ByteBuffer.allocate(8).putLong(300L).array());
        doThrow(new DataAccessResourceFailureException("database offline"))
                .when(repository).saveSimilarity(1L, 2L, .8, Instant.EPOCH, 300L);

        assertThrows(DataAccessResourceFailureException.class, () -> listener.onSimilarity(record, acknowledgment));

        verifyNoInteractions(acknowledgment);
    }

    @Test
    void missingOrMalformedVersionNeverAcknowledgesSimilarity() {
        var record = similarityRecord();
        assertThrows(IllegalArgumentException.class, () -> listener.onSimilarity(record, acknowledgment));
        record.headers().add(KafkaTopics.SOURCE_OFFSET_HEADER, new byte[]{1, 2});
        assertThrows(IllegalArgumentException.class, () -> listener.onSimilarity(record, acknowledgment));
        verifyNoInteractions(repository, acknowledgment);
    }

    @Test
    void unexpectedPartitionStopsProcessingRatherThanMixingIncomparableOffsets() {
        var record = new ConsumerRecord<>(KafkaTopics.USER_ACTIONS, 1, 0L, 1L, actionRecord().value());
        assertThrows(IllegalStateException.class, () -> listener.onAction(record, acknowledgment));
        verifyNoInteractions(repository, acknowledgment);
    }

    private ConsumerRecord<Long, UserActionAvro> actionRecord() {
        return new ConsumerRecord<>(KafkaTopics.USER_ACTIONS, 0, 22L, 1L,
                new UserActionAvro(1L, 2L, ActionTypeAvro.LIKE, Instant.EPOCH));
    }

    private ConsumerRecord<String, EventSimilarityAvro> similarityRecord() {
        return new ConsumerRecord<>(KafkaTopics.EVENT_SIMILARITY, 0, 900L, "1:2",
                new EventSimilarityAvro(1L, 2L, .8, Instant.EPOCH));
    }
}
