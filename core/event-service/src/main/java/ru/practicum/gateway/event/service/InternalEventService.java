package ru.practicum.gateway.event.service;

import feign.FeignException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.practicum.contracts.EventParticipation;
import ru.practicum.gateway.event.client.RequestServiceClient;
import ru.practicum.gateway.event.model.Event;
import ru.practicum.gateway.event.repository.EventRepository;
import ru.practicum.gateway.exception.NotFoundException;
import ru.practicum.gateway.exception.ServiceUnavailableException;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class InternalEventService {
    private final EventRepository eventRepository;
    private final RequestServiceClient requestClient;

    public EventParticipation getEvent(Long eventId) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new NotFoundException("Event with id " + eventId + " not found"));
        return new EventParticipation(event.getId(), event.getInitiatorId(), event.getState().name(),
                event.getParticipantLimit(), event.getRequestModeration());
    }

    @Transactional
    public void deleteByInitiator(Long userId) {
        List<Long> eventIds = eventRepository.findIdsByInitiatorId(userId);
        if (eventIds.isEmpty()) {
            return;
        }
        try {
            requestClient.deleteByEvents(eventIds);
        } catch (FeignException exception) {
            throw new ServiceUnavailableException("Cannot delete events while request service is unavailable", exception);
        }
        eventRepository.deleteAllByIdInBatch(eventIds);
    }
}
