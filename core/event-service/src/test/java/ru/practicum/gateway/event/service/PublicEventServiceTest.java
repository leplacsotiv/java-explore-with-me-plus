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
import org.springframework.web.client.RestClientException;
import ru.practicum.gateway.category.model.Category;
import ru.practicum.gateway.event.client.RequestCountsConfiguration;
import ru.practicum.gateway.event.client.RequestServiceClient;
import ru.practicum.gateway.event.dto.EventShortDto;
import ru.practicum.gateway.event.model.Event;
import ru.practicum.gateway.event.model.EventState;
import ru.practicum.gateway.event.repository.EventRepository;
import ru.practicum.gateway.exception.ServiceUnavailableException;
import ru.practicum.stats.client.StatsClient;
import ru.practicum.stats.dto.ViewStats;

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
    private StatsClient statsClient;
    private PublicEventService service;

    @BeforeEach
    void setUp() {
        RequestCountService counts = new RequestCountService(requestClient,
                new RequestCountsConfiguration().requestCountsCircuitBreaker());
        service = new PublicEventService(eventRepository, counts, statsClient);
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
        verifyNoInteractions(statsClient);
    }

    @Test
    void viewsSortPrecedesPaginationAndUsesOriginalStatsApplication() {
        givenEvents(List.of(event(1, 1), event(2, 1), event(3, 1)));
        when(requestClient.getConfirmedCounts(anyList())).thenReturn(Map.of());
        when(statsClient.getStats(any(), any(), anyList(), eq(true))).thenReturn(List.of(
                new ViewStats("ewm-main-service", "/events/1", 5L),
                new ViewStats("ewm-main-service", "/events/2", 10L),
                new ViewStats("ewm-main-service", "/events/3", 7L),
                new ViewStats("another-app", "/events/1", 100L)));

        List<EventShortDto> result = list(false, "VIEWS", 1, 1);

        assertEquals(3L, result.getFirst().getId());
        assertEquals(7L, result.getFirst().getViews());
    }

    @Test
    void publishedEventRemainsReadableDuringBothEnrichmentOutages() {
        when(eventRepository.findByIdAndState(1L, EventState.PUBLISHED)).thenReturn(Optional.of(event(1, 1)));
        when(requestClient.getConfirmedCounts(anyList())).thenThrow(unavailable());
        when(statsClient.getStats(any(), any(), anyList(), eq(true)))
                .thenThrow(new RestClientException("stats unavailable"));

        var result = service.getEvent(1L);

        assertEquals(0L, result.getConfirmedRequests());
        assertEquals(0L, result.getViews());
        assertEquals(11L, result.getInitiator().getId());
        assertEquals("Initiator snapshot", result.getInitiator().getName());
    }

    @Test
    void emptyResultDoesNotMakeRemoteCalls() {
        givenEvents(List.of());

        assertTrue(list(false, "EVENT_DATE", 0, 10).isEmpty());

        verifyNoInteractions(requestClient, statsClient);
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
