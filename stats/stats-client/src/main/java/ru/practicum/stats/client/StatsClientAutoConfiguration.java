package ru.practicum.stats.client;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
public class StatsClientAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public StatsClient statsClient(
            ObjectProvider<DiscoveryClient> discoveryClient,
            @Value("${stats.client.discovery-enabled:false}") boolean useDiscovery,
            @Value("${stats-server.url:}") String legacyUrl) {
        if (useDiscovery) {
            DiscoveryClient client = discoveryClient.getIfAvailable();
            if (client == null) {
                throw new IllegalStateException("DiscoveryClient недоступен для StatsClient");
            }
            return new StatsClient(client);
        }
        if (legacyUrl.isBlank()) {
            throw new IllegalStateException("Не задан stats-server.url для клиента без service discovery");
        }
        return new StatsClient(legacyUrl);
    }
}
