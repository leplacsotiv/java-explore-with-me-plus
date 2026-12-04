package ru.practicum.gateway.request.service;

import feign.FeignException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.springframework.context.ApplicationEventPublisher;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.practicum.contracts.EventParticipation;
import ru.practicum.gateway.exception.ConflictException;
import ru.practicum.gateway.exception.NotFoundException;
import ru.practicum.gateway.request.client.EventClient;
import ru.practicum.gateway.request.client.UserClient;
import ru.practicum.gateway.request.dto.EventRequestStatusUpdateRequest;
import ru.practicum.gateway.request.dto.EventRequestStatusUpdateResult;
import ru.practicum.gateway.request.model.ParticipationRequest;
import ru.practicum.gateway.request.model.RequestStatus;
import ru.practicum.gateway.request.repository.EventRequestLock;
import ru.practicum.gateway.request.repository.EventRequestsCount;
import ru.practicum.gateway.request.repository.ParticipationRequestRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PrivateRequestServiceTest {
    @Mock
    private ParticipationRequestRepository requestRepository;
    @Mock
    private EventClient eventClient;
    @Mock
    private UserClient userClient;
    @Mock
    private EventRequestLock eventRequestLock;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @InjectMocks
    private PrivateRequestService requestService;

    @Test
    void confirmationValidatesOwnershipOfEveryRequestBeforeMutatingAny() {
        mockEvent(2, true);
        ParticipationRequest own = request(10L, 1L, RequestStatus.PENDING);
        ParticipationRequest foreign = request(11L, 2L, RequestStatus.PENDING);
        when(requestRepository.findAllById(List.of(10L, 11L))).thenReturn(List.of(own, foreign));

        assertThrows(ConflictException.class,
                () -> requestService.changeRequestStatus(1L, 1L, update("CONFIRMED", 10L, 11L)));

        assertEquals(RequestStatus.PENDING, own.getStatus());
        assertEquals(RequestStatus.PENDING, foreign.getStatus());
        verify(requestRepository, never()).saveAll(anyList());
        verify(requestRepository, never()).countByEventIdAndStatus(any(), any());
    }

    @Test
    void confirmationRequiresEveryRequestedIdToExist() {
        mockEvent(2, true);
        ParticipationRequest own = request(10L, 1L, RequestStatus.PENDING);
        when(requestRepository.findAllById(List.of(10L, 11L))).thenReturn(List.of(own));

        assertThrows(NotFoundException.class,
                () -> requestService.changeRequestStatus(1L, 1L, update("CONFIRMED", 10L, 11L)));

        assertEquals(RequestStatus.PENDING, own.getStatus());
        verify(requestRepository, never()).saveAll(anyList());
    }

    @Test
    void confirmationRejectsAlreadyProcessedRequestWithoutChangingOtherRequests() {
        mockEvent(2, true);
        ParticipationRequest pending = request(10L, 1L, RequestStatus.PENDING);
        ParticipationRequest canceled = request(11L, 1L, RequestStatus.CANCELED);
        when(requestRepository.findAllById(List.of(10L, 11L))).thenReturn(List.of(pending, canceled));

        assertThrows(ConflictException.class,
                () -> requestService.changeRequestStatus(1L, 1L, update("CONFIRMED", 10L, 11L)));

        assertEquals(RequestStatus.PENDING, pending.getStatus());
        verify(requestRepository, never()).saveAll(anyList());
    }

    @Test
    void confirmationReservesLastSlotUnderEventLockAndRejectsOverflow() {
        mockEvent(2, true);
        ParticipationRequest first = request(10L, 1L, RequestStatus.PENDING);
        ParticipationRequest second = request(11L, 1L, RequestStatus.PENDING);
        when(requestRepository.findAllById(List.of(10L, 11L))).thenReturn(List.of(first, second));
        when(requestRepository.countByEventIdAndStatus(1L, RequestStatus.CONFIRMED)).thenReturn(1L);

        EventRequestStatusUpdateResult result = requestService.changeRequestStatus(1L, 1L,
                update("CONFIRMED", 10L, 11L));

        assertEquals(1, result.getConfirmedRequests().size());
        assertEquals(1, result.getRejectedRequests().size());
        assertEquals(RequestStatus.CONFIRMED, first.getStatus());
        assertEquals(RequestStatus.REJECTED, second.getStatus());
        InOrder order = inOrder(eventRequestLock, requestRepository);
        order.verify(eventRequestLock).lock(1L);
        order.verify(requestRepository).findAllById(List.of(10L, 11L));
        order.verify(requestRepository).countByEventIdAndStatus(1L, RequestStatus.CONFIRMED);
        order.verify(requestRepository).saveAll(List.of(first, second));
    }

    @Test
    void confirmationAtFullCapacityFailsWithoutMutation() {
        mockEvent(1, true);
        ParticipationRequest pending = request(10L, 1L, RequestStatus.PENDING);
        when(requestRepository.findAllById(List.of(10L))).thenReturn(List.of(pending));
        when(requestRepository.countByEventIdAndStatus(1L, RequestStatus.CONFIRMED)).thenReturn(1L);

        assertThrows(ConflictException.class,
                () -> requestService.changeRequestStatus(1L, 1L, update("CONFIRMED", 10L)));

        assertEquals(RequestStatus.PENDING, pending.getStatus());
        verify(requestRepository, never()).saveAll(anyList());
    }

    @Test
    void rejectionStillWorksWhenEventIsFull() {
        mockEvent(1, true);
        ParticipationRequest pending = request(10L, 1L, RequestStatus.PENDING);
        when(requestRepository.findAllById(List.of(10L))).thenReturn(List.of(pending));
        when(requestRepository.countByEventIdAndStatus(1L, RequestStatus.CONFIRMED)).thenReturn(1L);

        EventRequestStatusUpdateResult result = requestService.changeRequestStatus(1L, 1L,
                update("REJECTED", 10L));

        assertTrue(result.getConfirmedRequests().isEmpty());
        assertEquals(1, result.getRejectedRequests().size());
        assertEquals(RequestStatus.REJECTED, pending.getStatus());
    }

    @Test
    void duplicateIdsDoNotConsumeCapacityTwice() {
        mockEvent(1, true);
        when(requestRepository.findAllById(List.of(10L)))
                .thenReturn(List.of(request(10L, 1L, RequestStatus.PENDING)));

        EventRequestStatusUpdateResult result = requestService.changeRequestStatus(1L, 1L,
                update("CONFIRMED", 10L, 10L));

        assertEquals(1, result.getConfirmedRequests().size());
    }

    @Test
    void otherUserCannotReadOrModerateEventRequests() {
        mockEvent(1, true);

        assertThrows(NotFoundException.class, () -> requestService.getEventParticipants(2L, 1L));
        assertThrows(NotFoundException.class,
                () -> requestService.changeRequestStatus(2L, 1L, update("CONFIRMED", 10L)));

        verifyNoInteractions(requestRepository, eventRequestLock);
    }

    @Test
    void creationWithoutModerationChecksCapacityUnderSameEventLock() {
        mockEvent(1, false);
        when(requestRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        assertEquals(RequestStatus.CONFIRMED, requestService.addParticipationRequest(2L, 1L).getStatus());

        InOrder order = inOrder(eventRequestLock, requestRepository, eventPublisher);
        order.verify(eventRequestLock).lock(1L);
        order.verify(requestRepository).existsByEventIdAndRequesterId(1L, 2L);
        order.verify(requestRepository).countByEventIdAndStatus(1L, RequestStatus.CONFIRMED);
        order.verify(requestRepository).save(any());
        order.verify(eventPublisher).publishEvent(new ParticipationRegistered(2L, 1L));
    }

    @Test
    void creationRejectsDuplicateEvenWhenExistingRequestWasCanceled() {
        mockEvent(1, true);
        when(requestRepository.existsByEventIdAndRequesterId(1L, 2L)).thenReturn(true);

        assertThrows(ConflictException.class, () -> requestService.addParticipationRequest(2L, 1L));

        verify(requestRepository, never()).save(any());
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void creationFailsWithoutSavingWhenRemoteEventIsUnavailable() {
        FeignException unavailable = mock(FeignException.class);
        when(eventClient.getEvent(1L)).thenThrow(unavailable);

        assertSame(unavailable, assertThrows(FeignException.class,
                () -> requestService.addParticipationRequest(2L, 1L)));

        verifyNoInteractions(requestRepository, eventRequestLock);
    }

    @Test
    void cancellationLoadsEntityOnlyAfterTakingEventLock() {
        when(requestRepository.findEventId(10L, 2L)).thenReturn(Optional.of(1L));
        ParticipationRequest pending = request(10L, 1L, RequestStatus.PENDING);
        when(requestRepository.findByIdAndRequesterId(10L, 2L)).thenReturn(Optional.of(pending));
        when(requestRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        assertEquals(RequestStatus.CANCELED, requestService.cancelRequest(2L, 10L).getStatus());

        InOrder order = inOrder(eventRequestLock, requestRepository);
        order.verify(requestRepository).findEventId(10L, 2L);
        order.verify(eventRequestLock).lock(1L);
        order.verify(requestRepository).findByIdAndRequesterId(10L, 2L);
        order.verify(requestRepository).save(pending);
    }

    @Test
    void confirmedCountsAreFetchedInOneBatch() {
        EventRequestsCount count = mock(EventRequestsCount.class);
        when(count.getEventId()).thenReturn(1L);
        when(count.getConfirmedRequests()).thenReturn(3L);
        when(requestRepository.countByEventIdsAndStatus(List.of(1L, 2L), RequestStatus.CONFIRMED))
                .thenReturn(List.of(count));

        assertEquals(Map.of(1L, 3L), requestService.getConfirmedCounts(List.of(1L, 2L)));

        verify(requestRepository).countByEventIdsAndStatus(List.of(1L, 2L), RequestStatus.CONFIRMED);
        verifyNoMoreInteractions(requestRepository);
        verifyNoInteractions(eventClient, userClient);
    }

    @Test
    void eventCleanupLocksDistinctEventIdsInStableOrder() {
        requestService.deleteByEvents(List.of(3L, 1L, 3L));

        InOrder order = inOrder(eventRequestLock, requestRepository);
        order.verify(eventRequestLock).lock(1L);
        order.verify(eventRequestLock).lock(3L);
        order.verify(requestRepository).deleteByEventIds(List.of(3L, 1L, 3L));
        verifyNoInteractions(eventClient, userClient);
    }

    @Test
    void failedInsertDoesNotPublishRegistration() {
        mockEvent(1, false);
        when(requestRepository.save(any())).thenThrow(new IllegalStateException("Database insert failed"));

        assertThrows(IllegalStateException.class, () -> requestService.addParticipationRequest(2L, 1L));

        verifyNoInteractions(eventPublisher);
    }

    @Test
    void pendingRegistrationStillPublishesSuccessfulSubmission() {
        mockEvent(1, true);
        when(requestRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        assertEquals(RequestStatus.PENDING, requestService.addParticipationRequest(2L, 1L).getStatus());

        verify(eventPublisher).publishEvent(new ParticipationRegistered(2L, 1L));
    }

    @Test
    void attendanceRequiresConfirmedStatusAndDoesNotCallEventService() {
        when(requestRepository.existsByEventIdAndRequesterIdAndStatus(1L, 2L, RequestStatus.CONFIRMED))
                .thenReturn(true, false);

        assertTrue(requestService.hasAttended(2L, 1L));
        assertFalse(requestService.hasAttended(2L, 1L));

        verify(requestRepository, times(2)).existsByEventIdAndRequesterIdAndStatus(1L, 2L, RequestStatus.CONFIRMED);
        verifyNoInteractions(eventClient, userClient, eventPublisher);
    }

    private void mockEvent(int limit, boolean moderation) {
        when(eventClient.getEvent(1L)).thenReturn(new EventParticipation(1L, 1L, "PUBLISHED", limit, moderation));
    }

    private ParticipationRequest request(Long id, Long eventId, RequestStatus status) {
        return ParticipationRequest.builder().id(id).eventId(eventId).requesterId(id + 1)
                .created(LocalDateTime.now()).status(status).build();
    }

    private EventRequestStatusUpdateRequest update(String status, Long... requestIds) {
        return EventRequestStatusUpdateRequest.builder().requestIds(List.of(requestIds)).status(status).build();
    }
}
