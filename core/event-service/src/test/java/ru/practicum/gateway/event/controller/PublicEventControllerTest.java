package ru.practicum.gateway.event.controller;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;
import ru.practicum.gateway.event.dto.EventFullDto;
import ru.practicum.gateway.event.service.PublicEventService;
import ru.practicum.gateway.exception.NotFoundException;
import ru.practicum.gateway.exception.ServiceUnavailableException;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PublicEventController.class)
class PublicEventControllerTest {
    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private PublicEventService eventService;

    @Test
    void getEventsReturnsEmptyList() throws Exception {
        when(eventService.getEvents(isNull(), anyList(), isNull(), isNull(), isNull(),
                anyBoolean(), isNull(), anyInt(), anyInt())).thenReturn(List.of());

        mockMvc.perform(get("/events")
                        .param("categories", "1", "2")
                        .param("onlyAvailable", "true")
                        .param("from", "0")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    @Test
    void requiredCountsFailureReturnsServiceUnavailable() throws Exception {
        when(eventService.getEvents(isNull(), isNull(), isNull(), isNull(), isNull(),
                eq(true), isNull(), anyInt(), anyInt()))
                .thenThrow(new ServiceUnavailableException("Request counts are required"));

        mockMvc.perform(get("/events").param("onlyAvailable", "true"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("SERVICE_UNAVAILABLE"));
    }

    @Test
    void getEventReturnsNotFoundError() throws Exception {
        when(eventService.getEvent(any(Long.class), any(Long.class)))
                .thenThrow(new NotFoundException("Event with id=13 was not found"));

        mockMvc.perform(get("/events/{id}", 13).header("X-EWM-USER-ID", 7))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value("NOT_FOUND"))
                .andExpect(jsonPath("$.reason").value("The required object was not found."))
                .andExpect(jsonPath("$.message").value("Event with id=13 was not found"))
                .andExpect(jsonPath("$.timestamp").isString());
    }

    @Test
    void publicEventRequiresUserHeaderAndPositiveIds() throws Exception {
        mockMvc.perform(get("/events/1")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/events/1").header("X-EWM-USER-ID", 0)).andExpect(status().isBadRequest());
        mockMvc.perform(get("/events/0").header("X-EWM-USER-ID", 7)).andExpect(status().isBadRequest());
        verifyNoInteractions(eventService);
    }

    @Test
    void responseExposesFractionalRatingInsteadOfViews() throws Exception {
        when(eventService.getEvent(1L, 7L)).thenReturn(EventFullDto.builder().id(1L).rating(0.4).build());
        mockMvc.perform(get("/events/1").header("X-EWM-USER-ID", 7))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rating").value(0.4))
                .andExpect(jsonPath("$.views").doesNotExist());
    }

    @Test
    void recommendationsUseDefaultLimitAndDedicatedRoute() throws Exception {
        when(eventService.getRecommendations(7L, 10)).thenReturn(List.of());
        mockMvc.perform(get("/events/recommendations").header("X-EWM-USER-ID", 7))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        verify(eventService).getRecommendations(7L, 10);
    }

    @Test
    void recommendationsRejectMissingUserAndInvalidLimit() throws Exception {
        mockMvc.perform(get("/events/recommendations")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/events/recommendations").header("X-EWM-USER-ID", 7).param("maxResults", "0"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/events/recommendations").header("X-EWM-USER-ID", 7).param("maxResults", "1001"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(eventService);
    }

    @Test
    void likeUsesUserHeaderAndPutRoute() throws Exception {
        mockMvc.perform(put("/events/1/like").header("X-EWM-USER-ID", 7)).andExpect(status().isOk());
        verify(eventService).like(1L, 7L);
    }

    @Test
    void likeRejectsMissingAndNonpositiveUser() throws Exception {
        mockMvc.perform(put("/events/1/like")).andExpect(status().isBadRequest());
        mockMvc.perform(put("/events/1/like").header("X-EWM-USER-ID", -1)).andExpect(status().isBadRequest());
        verifyNoInteractions(eventService);
    }

}
