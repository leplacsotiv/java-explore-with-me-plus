package ru.practicum.gateway.user.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;

@FeignClient(name = "event-service", configuration = CleanupFeignConfiguration.class)
public interface EventCleanupClient {
    @DeleteMapping("/internal/events/by-initiator/{userId}")
    void deleteByInitiator(@PathVariable("userId") long userId);
}
