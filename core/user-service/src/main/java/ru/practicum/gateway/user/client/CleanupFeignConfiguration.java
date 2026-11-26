package ru.practicum.gateway.user.client;

import feign.Retryer;
import org.springframework.context.annotation.Bean;

public class CleanupFeignConfiguration {
    @Bean
    public Retryer cleanupRetryer() {
        return Retryer.NEVER_RETRY;
    }
}
