package ru.practicum.gateway.event.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;
import ru.practicum.contracts.UserSummary;
import ru.practicum.gateway.category.model.Category;
import ru.practicum.gateway.category.repository.CategoryRepository;
import ru.practicum.gateway.event.client.UserDirectory;
import ru.practicum.gateway.event.dto.NewEventDto;
import ru.practicum.gateway.event.model.Event;
import ru.practicum.gateway.event.repository.EventRepository;
import ru.practicum.gateway.exception.ServiceUnavailableException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PrivateEventServiceTest {
    private final EventRepository events = mock(EventRepository.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final CategoryRepository categories = mock(CategoryRepository.class);
    private final RequestCountService counts = mock(RequestCountService.class);
    private final RatingService ratings = mock(RatingService.class);
    private final PrivateEventService service = new PrivateEventService(events, users, categories, counts, ratings);

    @Test
    void creationStoresUserIdAndNameSnapshot() {
        when(users.getUser(11L)).thenReturn(new UserSummary(11L, "Имя автора"));
        when(categories.findById(1L)).thenReturn(Optional.of(Category.builder().id(1L).name("Music").build()));
        when(events.save(any())).thenAnswer(call -> {
            Event event = call.getArgument(0);
            event.setId(100L);
            return event;
        });

        var result = service.createEvent(11L, NewEventDto.builder().category(1L)
                .eventDate(LocalDateTime.now().plusDays(1)).build());

        ArgumentCaptor<Event> saved = ArgumentCaptor.forClass(Event.class);
        verify(events).save(saved.capture());
        assertEquals(11L, saved.getValue().getInitiatorId());
        assertEquals("Имя автора", saved.getValue().getInitiatorName());
        assertEquals("Имя автора", result.getInitiator().getName());
        verifyNoInteractions(counts);
    }

    @Test
    void failedUserValidationDoesNotWriteEvent() {
        when(users.getUser(11L)).thenThrow(new ServiceUnavailableException("User service unavailable"));

        assertThrows(ServiceUnavailableException.class, () -> service.createEvent(11L, NewEventDto.builder().build()));

        verifyNoInteractions(events, categories, counts);
    }

    @Test
    void privateListKeepsExactOffsetAndFetchesCountsAsOneBatch() {
        when(users.getUser(11L)).thenReturn(new UserSummary(11L, "Имя автора"));
        when(events.findAllByInitiatorId(eq(11L), any())).thenReturn(List.of(
                Event.builder().id(1L).initiatorId(11L).initiatorName("Имя автора").build(),
                Event.builder().id(2L).initiatorId(11L).initiatorName("Имя автора").build()));
        when(counts.load(List.of(1L, 2L), false)).thenReturn(Map.of(2L, 3L));
        when(ratings.load(List.of(1L, 2L))).thenReturn(Map.of(1L, 0.4, 2L, 1.8));

        var result = service.getEvents(11L, 3, 2);

        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(events).findAllByInitiatorId(eq(11L), page.capture());
        assertEquals(3, page.getValue().getOffset());
        assertEquals(3L, result.get(1).getConfirmedRequests());
        assertEquals(1.8, result.get(1).getRating());
        verify(ratings).load(List.of(1L, 2L));
        verifyNoMoreInteractions(ratings);
        verify(counts).load(List.of(1L, 2L), false);
        verifyNoMoreInteractions(counts);
    }
}
