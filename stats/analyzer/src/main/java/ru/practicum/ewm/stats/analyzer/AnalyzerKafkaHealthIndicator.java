package ru.practicum.ewm.stats.analyzer;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class AnalyzerKafkaHealthIndicator implements HealthIndicator {
    private final KafkaListenerEndpointRegistry registry;

    public AnalyzerKafkaHealthIndicator(KafkaListenerEndpointRegistry registry) {
        this.registry = registry;
    }

    @Override
    public Health health() {
        for (String id : List.of("analyzer-actions", "analyzer-similarity")) {
            MessageListenerContainer container = registry.getListenerContainer(id);
            if (container == null || !container.isRunning() || container.getAssignedPartitions() == null
                    || container.getAssignedPartitions().isEmpty()) {
                return Health.down().withDetail("consumer", id)
                        .withDetail("reason", "Consumer stopped or has no assigned partition").build();
            }
        }
        return Health.up().build();
    }
}
