package ru.practicum.gateway.request.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import ru.practicum.gateway.request.dto.EventRequestStatusUpdateRequest;
import ru.practicum.gateway.request.dto.EventRequestStatusUpdateResult;
import ru.practicum.gateway.request.service.PrivateRequestService;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Preserves the five moderation scenarios formerly tested in explore-gateway EventControllerTest. */
@WebMvcTest(EventRequestController.class)
class LegacyModerationCompatibilityTest {
    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @MockBean
    private PrivateRequestService requestService;

    @Test
    void getRequestsForEventPrivate_ShouldReturnRequests() throws Exception {
        when(requestService.getEventParticipants(1L, 1L)).thenReturn(List.of());

        mockMvc.perform(get("/users/1/events/1/requests"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());

        verify(requestService).getEventParticipants(1L, 1L);
    }

    @Test
    void updateRequestStatusPrivate_ShouldReturnUpdated() throws Exception {
        EventRequestStatusUpdateRequest request = new EventRequestStatusUpdateRequest(List.of(1L, 2L), "CONFIRMED");
        when(requestService.changeRequestStatus(eq(1L), eq(1L), any(EventRequestStatusUpdateRequest.class)))
                .thenReturn(new EventRequestStatusUpdateResult(List.of(), List.of()));

        mockMvc.perform(patch("/users/1/events/1/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.confirmedRequests").isArray())
                .andExpect(jsonPath("$.rejectedRequests").isArray());

        verify(requestService).changeRequestStatus(1L, 1L, request);
    }

    @Test
    void updateRequestStatusPrivate_WithInvalidUserId_ShouldReturnBadRequest() throws Exception {
        // The retired proxy only forwarded zero IDs. The owning controller validates them.
        EventRequestStatusUpdateRequest request = new EventRequestStatusUpdateRequest(List.of(1L, 2L), "CONFIRMED");

        mockMvc.perform(patch("/users/0/events/1/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(requestService);
    }

    @Test
    void updateRequestStatusPrivate_WithEmptyRequestIds_ShouldReturnBadRequest() throws Exception {
        EventRequestStatusUpdateRequest request = new EventRequestStatusUpdateRequest(List.of(), "CONFIRMED");

        mockMvc.perform(patch("/users/1/events/1/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());

        verify(requestService, never()).changeRequestStatus(anyLong(), anyLong(), any());
    }

    @Test
    void updateRequestStatusPrivate_WithNullStatus_ShouldReturnBadRequest() throws Exception {
        EventRequestStatusUpdateRequest request = new EventRequestStatusUpdateRequest(List.of(1L, 2L), null);

        mockMvc.perform(patch("/users/1/events/1/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());

        verify(requestService, never()).changeRequestStatus(anyLong(), anyLong(), any());
    }
}
