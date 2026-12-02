package ru.practicum.gateway.event.service;

import feign.FeignException;
import feign.Request;
import feign.Response;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import ru.practicum.gateway.event.client.RequestServiceClient;
import ru.practicum.gateway.event.model.Event;
import ru.practicum.gateway.event.model.EventState;
import ru.practicum.gateway.event.repository.EventRepository;
import ru.practicum.gateway.exception.ServiceUnavailableException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class InternalEventServiceTest {
    private final EventRepository repository = mock(EventRepository.class);
    private final RequestServiceClient client = mock(RequestServiceClient.class);
    private final InternalEventService service = new InternalEventService(repository, client);

    @Test
    void participationMetadataNeverCallsRequestService() {
        when(repository.findById(1L)).thenReturn(Optional.of(Event.builder()
                .id(1L).initiatorId(2L).state(EventState.PUBLISHED)
                .participantLimit(10).requestModeration(true).build()));

        var result = service.getEvent(1L);

        assertEquals(2L, result.initiatorId());
        assertEquals("PUBLISHED", result.state());
        assertEquals(10, result.participantLimit());
        verifyNoInteractions(client);
    }

    @Test
    void deletesRemoteRequestsBeforeLocalEventsAndCanBeRepeated() {
        when(repository.findIdsByInitiatorId(2L)).thenReturn(List.of(1L, 3L), List.of());

        service.deleteByInitiator(2L);
        service.deleteByInitiator(2L);

        InOrder order = inOrder(client, repository);
        order.verify(repository).findIdsByInitiatorId(2L);
        order.verify(client).deleteByEvents(List.of(1L, 3L));
        order.verify(repository).deleteAllByIdInBatch(List.of(1L, 3L));
        order.verify(repository).findIdsByInitiatorId(2L);
        order.verifyNoMoreInteractions();
    }

    @Test
    void remoteFailureDoesNotDeleteLocalEvents() {
        when(repository.findIdsByInitiatorId(2L)).thenReturn(List.of(1L));
        Request request = Request.create(Request.HttpMethod.DELETE, "/internal/requests/by-events", Map.of(),
                null, StandardCharsets.UTF_8, null);
        doThrow(FeignException.errorStatus("deleteByEvents", Response.builder().status(503)
                .reason("Unavailable").request(request).build())).when(client).deleteByEvents(List.of(1L));

        assertThrows(ServiceUnavailableException.class, () -> service.deleteByInitiator(2L));

        verify(repository, never()).deleteAllByIdInBatch(any());
    }
}
