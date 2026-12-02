package ru.practicum.gateway.event.service;

import feign.FeignException;
import feign.Request;
import feign.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import io.grpc.Status;
import ru.practicum.ewm.stats.proto.ActionTypeProto;
import ru.practicum.ewm.stats.proto.RecommendedEventProto;
import ru.practicum.gateway.event.client.UserDirectory;
import ru.practicum.gateway.exception.BadRequestException;
import ru.practicum.gateway.exception.NotFoundException;
import ru.practicum.gateway.category.model.Category;
import ru.practicum.gateway.event.client.RequestCountsConfiguration;
import ru.practicum.gateway.event.client.RequestServiceClient;
import ru.practicum.gateway.event.dto.EventShortDto;
import ru.practicum.gateway.event.model.Event;
import ru.practicum.gateway.event.model.EventState;
import ru.practicum.gateway.event.repository.EventRepository;
import ru.practicum.gateway.exception.ServiceUnavailableException;
import ru.practicum.stats.client.AnalyzerClient;
import ru.practicum.stats.client.CollectorClient;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PublicEventServiceTest {
    @Mock
    private EventRepository eventRepository;
    @Mock
    private RequestServiceClient requestClient;
    @Mock
    private AnalyzerClient analyzerClient;
    @Mock
    private CollectorClient collectorClient;
    @Mock
    private UserDirectory userDirectory;
    private PublicEventService service;

    @BeforeEach
    void setUp() {
        RequestCountService counts = new RequestCountService(requestClient,
                new RequestCountsConfiguration().requestCountsCircuitBreaker());
        service = new PublicEventService(eventRepository, counts, new RatingService(analyzerClient),
                userDirectory, collectorClient, analyzerClient, requestClient);
    }

    @Test
    void eventListFetchesCountsInOneBatchAndRetainsSnapshot() {
        givenEvents(List.of(event(1, 10), event(2, 10)));
        when(requestClient.getConfirmedCounts(List.of(1L, 2L))).thenReturn(Map.of(1L, 3L));

        List<EventShortDto> result = list(false, "EVENT_DATE", 0, 10);

        assertEquals(List.of(3L, 0L), result.stream().map(EventShortDto::getConfirmedRequests).toList());
        assertEquals("Initiator snapshot", result.getFirst().getInitiator().getName());
        verify(requestClient).getConfirmedCounts(List.of(1L, 2L));
        verifyNoMoreInteractions(requestClient);
        verify(analyzerClient).ratings(List.of(1L, 2L));
        verifyNoInteractions(collectorClient, userDirectory);
    }

    @Test
    void availabilityIsFilteredBeforeOffsetAndLimit() {
        givenEvents(List.of(event(1, 1), event(2, 2), event(3, 0), event(4, 10)));
        when(requestClient.getConfirmedCounts(List.of(1L, 2L, 3L, 4L)))
                .thenReturn(Map.of(1L, 1L, 2L, 1L, 3L, 99L, 4L, 2L));

        List<EventShortDto> result = list(true, "EVENT_DATE", 1, 2);

        assertEquals(List.of(3L, 4L), result.stream().map(EventShortDto::getId).toList());
        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(eventRepository).findPublicEvents(any(), anyString(), anyBoolean(), anyList(), anyBoolean(),
                anyBoolean(), anyBoolean(), any(), any(), page.capture());
        assertTrue(page.getValue().isUnpaged());
    }

    @Test
    void unavailableRequestCountsLeaveOrdinaryListUsable() {
        givenEvents(List.of(event(1, 1)));
        when(requestClient.getConfirmedCounts(anyList())).thenThrow(unavailable());

        List<EventShortDto> result = list(false, "EVENT_DATE", 0, 10);

        assertEquals(0L, result.getFirst().getConfirmedRequests());
        assertEquals("Initiator snapshot", result.getFirst().getInitiator().getName());
    }

    @Test
    void unavailableRequestCountsCannotPretendEventHasFreePlaces() {
        givenEvents(List.of(event(1, 1)));
        when(requestClient.getConfirmedCounts(anyList())).thenThrow(unavailable());

        assertThrows(ServiceUnavailableException.class, () -> list(true, "EVENT_DATE", 0, 10));
        verifyNoInteractions(analyzerClient, collectorClient);
    }

    @Test
    void ratingSortPrecedesPaginationAndKeepsFractionalWeights() {
        givenEvents(List.of(event(1, 1), event(2, 1), event(3, 1)));
        when(requestClient.getConfirmedCounts(anyList())).thenReturn(Map.of());
        when(analyzerClient.ratings(List.of(1L, 2L, 3L))).thenReturn(Map.of(1L, 0.4, 2L, 1.8, 3L, 0.8));

        List<EventShortDto> result = list(false, "RATING", 1, 1);

        assertEquals(3L, result.getFirst().getId());
        assertEquals(0.8, result.getFirst().getRating());
    }

    @Test
    void publishedEventRemainsReadableDuringBothEnrichmentOutages() {
        when(eventRepository.findByIdAndState(1L, EventState.PUBLISHED)).thenReturn(Optional.of(event(1, 1)));
        when(requestClient.getConfirmedCounts(anyList())).thenThrow(unavailable());
        when(analyzerClient.ratings(anyList())).thenThrow(Status.UNAVAILABLE.asRuntimeException());
        doThrow(Status.DEADLINE_EXCEEDED.asRuntimeException()).when(collectorClient)
                .collect(7L, 1L, ActionTypeProto.ACTION_VIEW);

        var result = service.getEvent(1L, 7L);

        assertEquals(0L, result.getConfirmedRequests());
        assertEquals(0.0, result.getRating());
        assertEquals(11L, result.getInitiator().getId());
        assertEquals("Initiator snapshot", result.getInitiator().getName());
    }

    @Test
    void emptyResultDoesNotMakeRemoteCalls() {
        givenEvents(List.of());

        assertTrue(list(false, "EVENT_DATE", 0, 10).isEmpty());

        verifyNoInteractions(requestClient, analyzerClient, collectorClient, userDirectory);
    }

    @Test
    void successfulPublishedReadValidatesUserAndCollectsView() {
        when(eventRepository.findByIdAndState(1L, EventState.PUBLISHED)).thenReturn(Optional.of(event(1, 1)));
        when(analyzerClient.ratings(List.of(1L))).thenReturn(Map.of(1L, 0.4));

        var result = service.getEvent(1L, 7L);

        assertEquals(0.4, result.getRating());
        var order = inOrder(userDirectory, collectorClient);
        order.verify(userDirectory).getUser(7L);
        order.verify(collectorClient).collect(7L, 1L, ActionTypeProto.ACTION_VIEW);
    }

    @Test
    void missingOrUnpublishedEventDoesNotProduceView() {
        when(eventRepository.findByIdAndState(1L, EventState.PUBLISHED)).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> service.getEvent(1L, 7L));

        verifyNoInteractions(collectorClient, analyzerClient);
    }

    @Test
    void nonexistentUserDoesNotProduceView() {
        when(eventRepository.findByIdAndState(1L, EventState.PUBLISHED)).thenReturn(Optional.of(event(1, 1)));
        when(userDirectory.getUser(7L)).thenThrow(new NotFoundException("User not found"));

        assertThrows(NotFoundException.class, () -> service.getEvent(1L, 7L));

        verifyNoInteractions(collectorClient, analyzerClient);
    }

    @Test
    void recommendationsPreserveRankRemoveMissingUnpublishedAndDuplicateIds() {
        when(analyzerClient.recommendations(7L, 10)).thenReturn(List.of(
                recommendation(3, 0.95), recommendation(1, 0.9), recommendation(2, 0.8),
                recommendation(404, 0.7), recommendation(3, 0.6)));
        Event pending = event(2, 1);
        pending.setState(EventState.PENDING);
        when(eventRepository.findAllById(List.of(3L, 1L, 2L, 404L)))
                .thenReturn(List.of(event(1, 1), pending, event(3, 1)));
        when(analyzerClient.ratings(List.of(3L, 1L))).thenReturn(Map.of(3L, 8.4, 1L, 0.4));

        var result = service.getRecommendations(7L, 10);

        assertEquals(List.of(3L, 1L), result.stream().map(EventShortDto::getId).toList());
        assertEquals(8.4, result.getFirst().getRating());
        verify(requestClient).getConfirmedCounts(List.of(3L, 1L));
        verify(analyzerClient).ratings(List.of(3L, 1L));
        verifyNoInteractions(collectorClient);
    }

    @Test
    void coldStartRecommendationsAreEmptyWithoutExtraCalls() {
        when(analyzerClient.recommendations(7L, 10)).thenReturn(List.of());

        assertTrue(service.getRecommendations(7L, 10).isEmpty());

        verifyNoInteractions(eventRepository, requestClient, collectorClient);
        verify(analyzerClient, never()).ratings(anyList());
    }

    @Test
    void recommendationFailureIsNotDisguisedAsColdStart() {
        when(analyzerClient.recommendations(7L, 10)).thenThrow(Status.UNAVAILABLE.asRuntimeException());

        assertThrows(ServiceUnavailableException.class, () -> service.getRecommendations(7L, 10));
    }

    @Test
    void likeRequiresConfirmedParticipationAtPastEvent() {
        givenPastEvent();
        when(requestClient.hasAttended(7L, 1L)).thenReturn(true);

        service.like(1L, 7L);

        verify(userDirectory).getUser(7L);
        verify(collectorClient).collect(7L, 1L, ActionTypeProto.ACTION_LIKE);
        verifyNoInteractions(analyzerClient);
    }

    @Test
    void futureEventCannotBeLikedEvenWithConfirmedRequest() {
        when(eventRepository.findByIdAndState(1L, EventState.PUBLISHED)).thenReturn(Optional.of(event(1, 1)));

        assertThrows(BadRequestException.class, () -> service.like(1L, 7L));

        verifyNoInteractions(collectorClient, requestClient);
    }

    @Test
    void pendingCanceledRejectedOrAbsentRequestCannotAuthorizeLike() {
        givenPastEvent();
        when(requestClient.hasAttended(7L, 1L)).thenReturn(false);

        assertThrows(BadRequestException.class, () -> service.like(1L, 7L));

        verifyNoInteractions(collectorClient);
    }

    @Test
    void attendanceServiceFailureDoesNotAuthorizeLike() {
        givenPastEvent();
        when(requestClient.hasAttended(7L, 1L)).thenThrow(unavailable());

        assertThrows(ServiceUnavailableException.class, () -> service.like(1L, 7L));

        verifyNoInteractions(collectorClient);
    }

    @Test
    void collectorFailureDoesNotReportLikeSuccess() {
        givenPastEvent();
        when(requestClient.hasAttended(7L, 1L)).thenReturn(true);
        doThrow(Status.UNAVAILABLE.asRuntimeException()).when(collectorClient)
                .collect(7L, 1L, ActionTypeProto.ACTION_LIKE);

        assertThrows(ServiceUnavailableException.class, () -> service.like(1L, 7L));
    }

    @Test
    void ratingsFailureStillReturnsOrdinaryListWithoutViews() {
        givenEvents(List.of(event(1, 1)));
        when(analyzerClient.ratings(List.of(1L))).thenThrow(Status.DEADLINE_EXCEEDED.asRuntimeException());

        assertEquals(0.0, list(false, "EVENT_DATE", 0, 10).getFirst().getRating());

        verifyNoInteractions(collectorClient);
    }

    private void givenPastEvent() {
        Event past = event(1, 1);
        past.setEventDate(LocalDateTime.now().minusHours(1));
        when(eventRepository.findByIdAndState(1L, EventState.PUBLISHED)).thenReturn(Optional.of(past));
    }

    private RecommendedEventProto recommendation(long id, double score) {
        return RecommendedEventProto.newBuilder().setEventId(id).setScore(score).build();
    }

    private List<EventShortDto> list(boolean available, String sort, int from, int size) {
        return service.getEvents(null, null, null, null, null, available, sort, from, size);
    }

    private void givenEvents(List<Event> events) {
        when(eventRepository.findPublicEvents(any(), anyString(), anyBoolean(), anyList(), anyBoolean(),
                anyBoolean(), anyBoolean(), any(), any(), any())).thenReturn(events);
    }

    private Event event(long id, int limit) {
        return Event.builder().id(id).initiatorId(11L).initiatorName("Initiator snapshot")
                .category(Category.builder().id(1L).name("Music").build())
                .state(EventState.PUBLISHED).eventDate(LocalDateTime.now().plusDays(1))
                .participantLimit(limit).requestModeration(true).build();
    }

    private FeignException unavailable() {
        Request request = Request.create(Request.HttpMethod.GET, "/internal/requests/counts", Map.of(),
                null, StandardCharsets.UTF_8, null);
        return FeignException.errorStatus("getConfirmedCounts", Response.builder()
                .status(503).reason("Unavailable").request(request).build());
    }
}
