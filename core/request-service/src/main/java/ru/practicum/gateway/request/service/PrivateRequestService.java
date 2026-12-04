package ru.practicum.gateway.request.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;
import ru.practicum.contracts.EventParticipation;
import ru.practicum.gateway.exception.BadRequestException;
import ru.practicum.gateway.exception.ConflictException;
import ru.practicum.gateway.exception.NotFoundException;
import ru.practicum.gateway.request.client.EventClient;
import ru.practicum.gateway.request.client.UserClient;
import ru.practicum.gateway.request.dto.EventRequestStatusUpdateRequest;
import ru.practicum.gateway.request.dto.EventRequestStatusUpdateResult;
import ru.practicum.gateway.request.dto.ParticipationRequestDto;
import ru.practicum.gateway.request.mapper.RequestMapper;
import ru.practicum.gateway.request.model.ParticipationRequest;
import ru.practicum.gateway.request.model.RequestStatus;
import ru.practicum.gateway.request.repository.EventRequestLock;
import ru.practicum.gateway.request.repository.EventRequestsCount;
import ru.practicum.gateway.request.repository.ParticipationRequestRepository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PrivateRequestService {
    private final ParticipationRequestRepository requestRepository;
    private final EventClient eventClient;
    private final UserClient userClient;
    private final EventRequestLock eventRequestLock;
    private final ApplicationEventPublisher eventPublisher;

    public List<ParticipationRequestDto> getUserRequests(Long userId) {
        userClient.getUser(userId);
        return RequestMapper.toDtoList(requestRepository.findAllByRequesterId(userId));
    }

    @Transactional
    public ParticipationRequestDto addParticipationRequest(Long userId, Long eventId) {
        userClient.getUser(userId);
        EventParticipation event = eventClient.getEvent(eventId);
        if (!"PUBLISHED".equals(event.state())) {
            throw new ConflictException("Cannot participate in unpublished event");
        }
        if (event.initiatorId().equals(userId)) {
            throw new ConflictException("Event initiator cannot participate in own event");
        }

        eventRequestLock.lock(eventId);
        if (requestRepository.existsByEventIdAndRequesterId(eventId, userId)) {
            throw new ConflictException("Duplicate request already exists");
        }
        long confirmedCount = requestRepository.countByEventIdAndStatus(eventId, RequestStatus.CONFIRMED);
        checkCapacity(event, confirmedCount);
        RequestStatus status = !event.requestModeration() || event.participantLimit() == 0
                ? RequestStatus.CONFIRMED : RequestStatus.PENDING;
        ParticipationRequest request = ParticipationRequest.builder()
                .eventId(eventId)
                .requesterId(userId)
                .created(LocalDateTime.now())
                .status(status)
                .build();
        ParticipationRequest saved = requestRepository.save(request);
        eventPublisher.publishEvent(new ParticipationRegistered(userId, eventId));
        return RequestMapper.toParticipationRequestDto(saved);
    }

    @Transactional
    public ParticipationRequestDto cancelRequest(Long userId, Long requestId) {
        userClient.getUser(userId);
        Long eventId = requestRepository.findEventId(requestId, userId)
                .orElseThrow(() -> new NotFoundException("Request with id " + requestId + " not found"));
        eventRequestLock.lock(eventId);
        ParticipationRequest request = requestRepository.findByIdAndRequesterId(requestId, userId)
                .orElseThrow(() -> new NotFoundException("Request with id " + requestId + " not found"));
        if (request.getStatus() == RequestStatus.REJECTED || request.getStatus() == RequestStatus.CANCELED) {
            throw new BadRequestException("Request cannot be canceled because it is already " + request.getStatus());
        }
        request.setStatus(RequestStatus.CANCELED);
        return RequestMapper.toParticipationRequestDto(requestRepository.save(request));
    }

    public List<ParticipationRequestDto> getEventParticipants(Long userId, Long eventId) {
        checkEventOwner(userId, eventId);
        return RequestMapper.toDtoList(requestRepository.findAllByEventId(eventId));
    }

    @Transactional
    public EventRequestStatusUpdateResult changeRequestStatus(
            Long userId, Long eventId, EventRequestStatusUpdateRequest update) {
        EventParticipation event = checkEventOwner(userId, eventId);
        if (!event.requestModeration()) {
            throw new BadRequestException("Request moderation is disabled for this event");
        }
        RequestStatus target = parseTargetStatus(update.getStatus());
        List<Long> requestIds = update.getRequestIds().stream().distinct().toList();
        eventRequestLock.lock(eventId);
        List<ParticipationRequest> requests = requestRepository.findAllById(requestIds);
        if (requests.size() != requestIds.size()) {
            throw new NotFoundException("One or more requests were not found");
        }
        for (ParticipationRequest request : requests) {
            if (!eventId.equals(request.getEventId())) {
                throw new ConflictException("Request does not belong to this event");
            }
            if (request.getStatus() != RequestStatus.PENDING) {
                throw new ConflictException("Request must have status PENDING");
            }
        }

        long confirmedCount = requestRepository.countByEventIdAndStatus(eventId, RequestStatus.CONFIRMED);
        if (target == RequestStatus.CONFIRMED) {
            checkCapacity(event, confirmedCount);
        }
        List<ParticipationRequest> confirmed = new ArrayList<>();
        List<ParticipationRequest> rejected = new ArrayList<>();
        for (ParticipationRequest request : requests) {
            boolean hasCapacity = event.participantLimit() == 0 || confirmedCount < event.participantLimit();
            if (target == RequestStatus.CONFIRMED && hasCapacity) {
                request.setStatus(RequestStatus.CONFIRMED);
                confirmed.add(request);
                confirmedCount++;
            } else {
                request.setStatus(RequestStatus.REJECTED);
                rejected.add(request);
            }
        }
        requestRepository.saveAll(requests);
        return new EventRequestStatusUpdateResult(RequestMapper.toDtoList(confirmed), RequestMapper.toDtoList(rejected));
    }

    public boolean hasAttended(Long userId, Long eventId) {
        return requestRepository.existsByEventIdAndRequesterIdAndStatus(eventId, userId, RequestStatus.CONFIRMED);
    }

    public Map<Long, Long> getConfirmedCounts(List<Long> eventIds) {
        if (eventIds.isEmpty()) {
            return Map.of();
        }
        return requestRepository.countByEventIdsAndStatus(eventIds, RequestStatus.CONFIRMED).stream()
                .collect(Collectors.toMap(EventRequestsCount::getEventId, EventRequestsCount::getConfirmedRequests));
    }

    @Transactional
    public void deleteByEvents(List<Long> eventIds) {
        if (eventIds.isEmpty()) {
            return;
        }
        eventIds.stream().distinct().sorted().forEach(eventRequestLock::lock);
        requestRepository.deleteByEventIds(eventIds);
    }

    @Transactional
    public void deleteByUser(Long userId) {
        requestRepository.findEventIdsByRequesterId(userId).forEach(eventRequestLock::lock);
        requestRepository.deleteByRequesterId(userId);
    }

    private EventParticipation checkEventOwner(Long userId, Long eventId) {
        userClient.getUser(userId);
        EventParticipation event = eventClient.getEvent(eventId);
        if (!userId.equals(event.initiatorId())) {
            throw new NotFoundException("Event with id " + eventId + " not found");
        }
        return event;
    }

    private void checkCapacity(EventParticipation event, long confirmedCount) {
        if (event.participantLimit() != 0 && confirmedCount >= event.participantLimit()) {
            throw new ConflictException("Participant limit has been reached");
        }
    }

    private RequestStatus parseTargetStatus(String status) {
        if ("CONFIRMED".equals(status)) {
            return RequestStatus.CONFIRMED;
        }
        if ("REJECTED".equals(status)) {
            return RequestStatus.REJECTED;
        }
        throw new BadRequestException("Unknown status: " + status);
    }
}
