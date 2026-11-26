package ru.practicum.gateway.event.controller;

import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ru.practicum.contracts.EventParticipation;
import ru.practicum.gateway.event.service.InternalEventService;

@RestController
@RequestMapping("/internal/events")
@RequiredArgsConstructor
@Validated
public class InternalEventController {
    private final InternalEventService eventService;

    @GetMapping("/{eventId}")
    public EventParticipation getEvent(@PathVariable @Positive Long eventId) {
        return eventService.getEvent(eventId);
    }

    @DeleteMapping("/by-initiator/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteByInitiator(@PathVariable @Positive Long userId) {
        eventService.deleteByInitiator(userId);
    }
}
