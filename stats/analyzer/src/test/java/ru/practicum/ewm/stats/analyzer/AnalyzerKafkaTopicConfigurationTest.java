package ru.practicum.ewm.stats.analyzer;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.PropertySource;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import ru.practicum.stats.common.KafkaTopics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AnalyzerKafkaTopicConfigurationTest {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(ListenerConfiguration.class);

    @Test
    void testConfigurationRetainsExistingTopicNames() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            var registry = context.getBean(KafkaListenerEndpointRegistry.class);
            assertThat(registry.getListenerContainer("analyzer-actions").getContainerProperties().getTopics())
                    .containsExactly(KafkaTopics.USER_ACTIONS);
            assertThat(registry.getListenerContainer("analyzer-similarity").getContainerProperties().getTopics())
                    .containsExactly(KafkaTopics.EVENT_SIMILARITY);
            assertThat(registry.getListenerContainers()).allMatch(container -> !container.isRunning());
        });
    }

    @Test
    void listenerTopicsResolveOverridesWithoutStartingKafkaConsumers() {
        contextRunner.withPropertyValues("analyzer.kafka.actions-topic=custom.actions",
                "analyzer.kafka.similarity-topic=custom.similarities").run(context -> {
                    assertThat(context).hasNotFailed();
                    var registry = context.getBean(KafkaListenerEndpointRegistry.class);
                    assertThat(registry.getListenerContainer("analyzer-actions").getContainerProperties().getTopics())
                            .containsExactly("custom.actions");
                    assertThat(registry.getListenerContainer("analyzer-similarity").getContainerProperties().getTopics())
                            .containsExactly("custom.similarities");
                    assertThat(registry.getListenerContainers()).allMatch(container -> !container.isRunning());
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableKafka
    @EnableConfigurationProperties(KafkaProperties.class)
    @PropertySource("classpath:application-test.properties")
    @Import({AnalyzerKafkaConfiguration.class, AnalyzerKafkaListener.class})
    static class ListenerConfiguration {
        @Bean
        AnalyzerIngestionService ingestionService() {
            return mock(AnalyzerIngestionService.class);
        }
    }
}
