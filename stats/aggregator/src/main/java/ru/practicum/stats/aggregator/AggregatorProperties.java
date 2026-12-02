package ru.practicum.stats.aggregator;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties("aggregator.kafka")
public record AggregatorProperties(
        @DefaultValue("localhost:9092") String bootstrapServers,
        @DefaultValue("stats.user-actions.v1") String actionsTopic,
        @DefaultValue("stats.events-similarity.v1") String similarityTopic,
        @DefaultValue("ewm-aggregator-v1") String groupId,
        @DefaultValue("500ms") Duration pollTimeout,
        @DefaultValue("5s") Duration sendTimeout,
        @DefaultValue("500ms") Duration retryBackoff) {
}
