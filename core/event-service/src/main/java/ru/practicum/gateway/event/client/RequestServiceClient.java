package ru.practicum.gateway.event.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Map;

@FeignClient(name = "request-service")
public interface RequestServiceClient {
    @GetMapping("/internal/requests/counts")
    Map<Long, Long> getConfirmedCounts(@RequestParam("eventIds") List<Long> eventIds);

    @GetMapping("/internal/requests/attended")
    Boolean hasAttended(@RequestParam("userId") Long userId, @RequestParam("eventId") Long eventId);

    @DeleteMapping("/internal/requests/by-events")
    void deleteByEvents(@RequestParam("eventIds") List<Long> eventIds);
}
