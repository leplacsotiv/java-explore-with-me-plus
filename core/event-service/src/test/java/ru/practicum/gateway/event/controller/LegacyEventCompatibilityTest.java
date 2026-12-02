package ru.practicum.gateway.event.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import ru.practicum.gateway.event.service.AdminEventService;
import ru.practicum.gateway.event.service.PrivateEventService;
import ru.practicum.gateway.event.service.PublicEventService;
import ru.practicum.stats.client.StatsClient;
import ru.practicum.gateway.event.dto.*;


import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Preserves the 16 non-moderation event scenarios from the retired gateway.
 * Zero IDs now exercise the owning controller's validation instead of the old
 * proxy's mocked null responses, which misleadingly produced HTTP 200.
 */
@WebMvcTest({PublicEventController.class, PrivateEventController.class, AdminEventController.class})
class LegacyEventCompatibilityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private PublicEventService publicEventService;

    @MockBean
    private PrivateEventService privateEventService;

    @MockBean
    private AdminEventService adminEventService;

    @MockBean
    private StatsClient statsClient;

    private NewEventDto newEventDto;
    private UpdateEventUserRequest updateRequest;
    private UpdateEventAdminRequest adminUpdateRequest;

    @BeforeEach
    void setUp() {
        LocationDto locationDto = LocationDto.builder()
                .lat(55.7558)
                .lon(37.6173)
                .build();

        newEventDto = NewEventDto.builder()
                .annotation("Test annotation for new event")
                .category(1L)
                .description("Test description for new event")
                .eventDate(LocalDateTime.now().plusDays(2))
                .location(locationDto)
                .paid(false)
                .participantLimit(5)
                .requestModeration(true)
                .title("New Test Event")
                .build();

        updateRequest = UpdateEventUserRequest.builder()
                .annotation("Updated annotation for test")
                .description("Updated description for test")
                .title("Updated Title")
                .stateAction("SEND_TO_REVIEW")
                .build();

        adminUpdateRequest = UpdateEventAdminRequest.builder()
                .annotation("Admin updated annotation")
                .title("Admin Updated Title")
                .stateAction("PUBLISH_EVENT")
                .build();
    }

    @Test
    void getEventsPublic_ShouldReturnEvents() throws Exception {
        when(publicEventService.getEvents(any(), any(), any(), any(), any(), anyBoolean(), any(), anyInt(), anyInt()))
                .thenReturn(List.of());

        mockMvc.perform(get("/events")
                        .param("text", "test")
                        .param("categories", "1", "2")
                        .param("paid", "true")
                        .param("onlyAvailable", "true")
                        .param("from", "0")
                        .param("size", "10"))
                .andExpect(status().isOk());

        verify(publicEventService, times(1)).getEvents(
                eq("test"), eq(List.of(1L, 2L)), eq(true), isNull(), isNull(),
                eq(true), isNull(), eq(0), eq(10));
    }

    @Test
    void getEventsPublic_WithInvalidFrom_ShouldReturnBadRequest() throws Exception {
        mockMvc.perform(get("/events")
                        .param("from", "-1"))
                .andExpect(status().isBadRequest());

        verify(publicEventService, never()).getEvents(any(), any(), any(), any(), any(), anyBoolean(), any(), anyInt(), anyInt());
    }

    @Test
    void getEventsPublic_WithInvalidSize_ShouldReturnBadRequest() throws Exception {
        mockMvc.perform(get("/events")
                        .param("size", "0"))
                .andExpect(status().isBadRequest());

        verify(publicEventService, never()).getEvents(any(), any(), any(), any(), any(), anyBoolean(), any(), anyInt(), anyInt());
    }

    @Test
    void getEventByIdPublic_ShouldReturnEvent() throws Exception {
        when(publicEventService.getEvent(anyLong())).thenReturn(EventFullDto.builder().id(1L).build());

        mockMvc.perform(get("/events/1"))
                .andExpect(status().isOk());

        verify(publicEventService, times(1)).getEvent(1L);
    }

    @Test
    void getEventsByUserPrivate_ShouldReturnEvents() throws Exception {
        when(privateEventService.getEvents(anyLong(), anyInt(), anyInt()))
                .thenReturn(List.of());

        mockMvc.perform(get("/users/1/events")
                        .param("from", "0")
                        .param("size", "10"))
                .andExpect(status().isOk());

        verify(privateEventService, times(1)).getEvents(1L, 0, 10);
    }

    @Test
    void getEventsByUserPrivate_WithInvalidUserId_ShouldReturnBadRequest() throws Exception {
        mockMvc.perform(get("/users/0/events"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(privateEventService);
    }

    @Test
    void addEventPrivate_ShouldReturnCreated() throws Exception {
        when(privateEventService.createEvent(anyLong(), any(NewEventDto.class)))
                .thenReturn(EventFullDto.builder().id(1L).build());

        mockMvc.perform(post("/users/1/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(newEventDto)))
                .andExpect(status().isCreated());

        verify(privateEventService, times(1)).createEvent(eq(1L), any(NewEventDto.class));
    }

    @Test
    void addEventPrivate_WithInvalidUserId_ShouldReturnBadRequest() throws Exception {
        NewEventDto validDto = newEventDto;

        mockMvc.perform(post("/users/0/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validDto)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(privateEventService);
    }

    @Test
    void addEventPrivate_WithInvalidData_ShouldReturnBadRequest() throws Exception {
        NewEventDto invalidDto = NewEventDto.builder()
                .annotation("")
                .category(null)
                .build();

        mockMvc.perform(post("/users/1/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidDto)))
                .andExpect(status().isBadRequest());

        verify(privateEventService, never()).createEvent(anyLong(), any(NewEventDto.class));
    }

    @Test
    void getEventByIdPrivate_ShouldReturnEvent() throws Exception {
        when(privateEventService.getEventById(anyLong(), anyLong()))
                .thenReturn(EventFullDto.builder().id(1L).build());

        mockMvc.perform(get("/users/1/events/1"))
                .andExpect(status().isOk());

        verify(privateEventService, times(1)).getEventById(1L, 1L);
    }

    @Test
    void getEventByIdPrivate_WithInvalidUserId_ShouldReturnBadRequest() throws Exception {
        mockMvc.perform(get("/users/0/events/1"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(privateEventService);
    }

    @Test
    void updateEventPrivate_ShouldReturnUpdated() throws Exception {
        when(privateEventService.updateEvent(anyLong(), anyLong(), any(UpdateEventUserRequest.class)))
                .thenReturn(EventFullDto.builder().id(1L).build());

        mockMvc.perform(patch("/users/1/events/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateRequest)))
                .andExpect(status().isOk());

        verify(privateEventService, times(1)).updateEvent(eq(1L), eq(1L), any(UpdateEventUserRequest.class));
    }

    @Test
    void updateEventPrivate_WithInvalidUserId_ShouldReturnBadRequest() throws Exception {
        UpdateEventUserRequest validRequest = updateRequest;

        mockMvc.perform(patch("/users/0/events/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(privateEventService);
    }

    @Test
    void searchEventsAdmin_ShouldReturnEvents() throws Exception {
        when(adminEventService.getEvents(any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(List.of());

        mockMvc.perform(get("/admin/events")
                        .param("users", "1", "2")
                        .param("states", "PENDING", "PUBLISHED")
                        .param("categories", "1")
                        .param("rangeStart", "2026-01-01 00:00:00")
                        .param("rangeEnd", "2026-12-31 23:59:59")
                        .param("from", "0")
                        .param("size", "10"))
                .andExpect(status().isOk());

        verify(adminEventService).getEvents(List.of(1L, 2L), List.of("PENDING", "PUBLISHED"),
                List.of(1L), "2026-01-01 00:00:00", "2026-12-31 23:59:59", 0, 10);
    }

    @Test
    void searchEventsAdmin_WithInvalidFrom_ShouldReturnBadRequest() throws Exception {
        mockMvc.perform(get("/admin/events")
                        .param("from", "-1"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(adminEventService);
    }

    @Test
    void updateEventAdmin_ShouldReturnUpdated() throws Exception {
        when(adminEventService.updateEvent(eq(1L), any(UpdateEventAdminRequest.class)))
                .thenReturn(EventFullDto.builder().id(1L).build());

        mockMvc.perform(patch("/admin/events/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(adminUpdateRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1L));

        verify(adminEventService).updateEvent(1L, adminUpdateRequest);
    }
}
