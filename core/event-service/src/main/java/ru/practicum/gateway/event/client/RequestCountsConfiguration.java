package ru.practicum.gateway.event.client;

import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ru.practicum.gateway.exception.ServiceUnavailableException;

import java.time.Duration;

@Configuration
public class RequestCountsConfiguration {
    @Bean
    public CircuitBreaker requestCountsCircuitBreaker() {
        // Only the optional read is protected. Writes and existence checks must fail explicitly.
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowSize(10)
                .minimumNumberOfCalls(5)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(10))
                .permittedNumberOfCallsInHalfOpenState(2)
                .recordExceptions(FeignException.class, ServiceUnavailableException.class)
                .build();
        return CircuitBreaker.of("request-counts", config);
    }
}
