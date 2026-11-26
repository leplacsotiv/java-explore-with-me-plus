package ru.practicum.gateway.user.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;

@FeignClient(name = "request-service", configuration = CleanupFeignConfiguration.class)
public interface RequestCleanupClient {
    @DeleteMapping("/internal/requests/by-user/{userId}")
    void deleteByUser(@PathVariable("userId") long userId);
}
