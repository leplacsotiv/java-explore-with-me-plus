package ru.practicum.stats.client;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
public class StatsClientAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public CollectorClient collectorClient() {
        return new GrpcCollectorClient();
    }

    @Bean
    @ConditionalOnMissingBean
    public AnalyzerClient analyzerClient() {
        return new GrpcAnalyzerClient();
    }
}
