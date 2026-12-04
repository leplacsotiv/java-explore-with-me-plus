package ru.practicum.gateway.request.controller;

import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ru.practicum.gateway.request.service.PrivateRequestService;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/internal/requests")
@RequiredArgsConstructor
@Validated
public class InternalRequestController {
    private final PrivateRequestService requestService;

    @GetMapping("/attended")
    public boolean hasAttended(@RequestParam @Positive Long userId, @RequestParam @Positive Long eventId) {
        return requestService.hasAttended(userId, eventId);
    }

    @GetMapping("/counts")
    public Map<Long, Long> confirmedCounts(@RequestParam List<@Positive Long> eventIds) {
        return requestService.getConfirmedCounts(eventIds);
    }

    @DeleteMapping("/by-events")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteByEvents(@RequestParam List<@Positive Long> eventIds) {
        requestService.deleteByEvents(eventIds);
    }

    @DeleteMapping("/by-user/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteByUser(@PathVariable @Positive Long userId) {
        requestService.deleteByUser(userId);
    }
}
