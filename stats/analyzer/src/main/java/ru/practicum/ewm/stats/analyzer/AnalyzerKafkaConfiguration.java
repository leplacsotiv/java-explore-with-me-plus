package ru.practicum.ewm.stats.analyzer;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.Deserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.LongDeserializer;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.listener.CommonContainerStoppingErrorHandler;
import org.springframework.kafka.listener.ContainerProperties;
import ru.practicum.ewm.stats.avro.EventSimilarityAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;
import ru.practicum.stats.common.EventSimilarityDeserializer;
import ru.practicum.stats.common.UserActionDeserializer;

import java.util.HashMap;
import java.util.Map;

@Configuration
public class AnalyzerKafkaConfiguration {
    @Bean
    public ConcurrentKafkaListenerContainerFactory<Long, UserActionAvro> actionsKafkaListenerFactory(
            KafkaProperties properties) {
        return factory(properties, new LongDeserializer(), new UserActionDeserializer());
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, EventSimilarityAvro> similarityKafkaListenerFactory(
            KafkaProperties properties) {
        return factory(properties, new StringDeserializer(), new EventSimilarityDeserializer());
    }

    private <K, T> ConcurrentKafkaListenerContainerFactory<K, T> factory(
            KafkaProperties properties, Deserializer<K> keyDeserializer, Deserializer<T> deserializer) {
        Map<String, Object> config = new HashMap<>(properties.buildConsumerProperties(null));
        config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        var factory = new ConcurrentKafkaListenerContainerFactory<K, T>();
        factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(config, keyDeserializer, deserializer));
        factory.setConcurrency(1);
        factory.setAutoStartup(properties.getListener().isAutoStartup());
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.MANUAL_IMMEDIATE);
        factory.getContainerProperties().setSyncCommits(true);
        // A poison record or a DB failure stops this consumer; it is never silently skipped.
        factory.setCommonErrorHandler(new CommonContainerStoppingErrorHandler());
        return factory;
    }
}
