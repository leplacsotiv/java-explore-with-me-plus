package ru.practicum.ewm.stats.analyzer;

import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Status;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AnalyzerKafkaHealthIndicatorTest {
    @Test
    void healthRequiresBothConsumersRunningAndAssigned() {
        var registry = mock(KafkaListenerEndpointRegistry.class);
        var health = new AnalyzerKafkaHealthIndicator(registry);
        assertEquals(Status.DOWN, health.health().getStatus());

        var actions = mock(MessageListenerContainer.class);
        var similarities = mock(MessageListenerContainer.class);
        when(registry.getListenerContainer("analyzer-actions")).thenReturn(actions);
        when(registry.getListenerContainer("analyzer-similarity")).thenReturn(similarities);
        when(actions.isRunning()).thenReturn(true);
        when(similarities.isRunning()).thenReturn(true);
        assertEquals(Status.DOWN, health.health().getStatus());

        when(actions.getAssignedPartitions()).thenReturn(List.of(new TopicPartition("actions", 0)));
        when(similarities.getAssignedPartitions()).thenReturn(List.of(new TopicPartition("similarities", 0)));
        assertEquals(Status.UP, health.health().getStatus());

        when(similarities.isRunning()).thenReturn(false);
        assertEquals(Status.DOWN, health.health().getStatus());
    }
}
