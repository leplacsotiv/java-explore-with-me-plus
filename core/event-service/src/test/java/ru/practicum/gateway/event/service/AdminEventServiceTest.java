package ru.practicum.gateway.event.service;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import ru.practicum.gateway.category.repository.CategoryRepository;
import ru.practicum.gateway.event.model.Event;
import ru.practicum.gateway.event.repository.EventRepository;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AdminEventServiceTest {
    @Test
    void adminListFetchesFractionalRatingsInOneBatch() {
        EventRepository events = mock(EventRepository.class);
        RequestCountService counts = mock(RequestCountService.class);
        RatingService ratings = mock(RatingService.class);
        AdminEventService service = new AdminEventService(events, mock(CategoryRepository.class), counts, ratings);
        when(events.findAll(any(Specification.class), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(
                Event.builder().id(1L).initiatorId(7L).initiatorName("Author").build(),
                Event.builder().id(2L).initiatorId(7L).initiatorName("Author").build())));
        when(ratings.load(List.of(1L, 2L))).thenReturn(Map.of(1L, 0.4, 2L, 1.8));

        var result = service.getEvents(null, null, null, null, null, 0, 10);

        assertEquals(0.4, result.getFirst().getRating());
        assertEquals(1.8, result.get(1).getRating());
        verify(ratings).load(List.of(1L, 2L));
        verifyNoMoreInteractions(ratings);
    }
}
