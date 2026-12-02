package ru.practicum.gateway.compilation.service;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import ru.practicum.gateway.compilation.model.Compilation;
import ru.practicum.gateway.compilation.repository.CompilationRepository;
import ru.practicum.gateway.event.client.RequestCountsConfiguration;
import ru.practicum.gateway.event.client.RequestServiceClient;
import ru.practicum.gateway.event.model.Event;
import ru.practicum.gateway.event.model.EventState;
import ru.practicum.gateway.event.repository.EventRepository;
import ru.practicum.gateway.event.service.PublicEventService;
import ru.practicum.gateway.event.service.RequestCountService;
import ru.practicum.stats.client.AnalyzerClient;
import ru.practicum.stats.client.CollectorClient;
import ru.practicum.gateway.event.client.UserDirectory;
import ru.practicum.gateway.event.service.RatingService;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PublicCompilationServiceTest {
    @Test
    void allCompilationEventsShareOneCountsAndRatingsRequest() {
        CompilationRepository compilations = mock(CompilationRepository.class);
        RequestServiceClient requests = mock(RequestServiceClient.class);
        AnalyzerClient analyzer = mock(AnalyzerClient.class);
        PublicEventService events = new PublicEventService(mock(EventRepository.class),
                new RequestCountService(requests, new RequestCountsConfiguration().requestCountsCircuitBreaker()),
                new RatingService(analyzer), mock(UserDirectory.class), mock(CollectorClient.class), analyzer, requests);
        PublicCompilationService service = new PublicCompilationService(compilations, events);
        Event first = event(1, EventState.PUBLISHED);
        Event second = event(2, EventState.PUBLISHED);
        Event pending = event(3, EventState.PENDING);
        when(compilations.findAll(any(Pageable.class))).thenReturn(new PageImpl<>(List.of(
                compilation(1, Set.of(first, pending)), compilation(2, Set.of(first, second)))));
        when(requests.getConfirmedCounts(anyList())).thenReturn(Map.of(1L, 4L, 2L, 2L));

        var result = service.getCompilations(null, 0, 10);

        assertEquals(1, result.getFirst().events().size());
        assertEquals(4L, result.getFirst().events().getFirst().getConfirmedRequests());
        assertEquals(2, result.get(1).events().size());
        verify(requests).getConfirmedCounts(argThat(ids -> ids.size() == 2 && ids.containsAll(List.of(1L, 2L))));
        verifyNoMoreInteractions(requests);
        verify(analyzer).ratings(argThat(ids -> ids.size() == 2 && ids.containsAll(List.of(1L, 2L))));
        verifyNoMoreInteractions(analyzer);
    }

    private Event event(long id, EventState state) {
        return Event.builder().id(id).initiatorId(11L).initiatorName("Snapshot").state(state).build();
    }

    private Compilation compilation(long id, Set<Event> events) {
        Compilation compilation = new Compilation();
        compilation.setId(id);
        compilation.setEvents(events);
        compilation.setPinned(false);
        compilation.setTitle("Compilation " + id);
        return compilation;
    }
}
