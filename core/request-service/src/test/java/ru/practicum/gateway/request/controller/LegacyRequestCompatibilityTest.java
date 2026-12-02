package ru.practicum.gateway.request.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;
import ru.practicum.gateway.exception.NotFoundException;
import ru.practicum.gateway.request.dto.ParticipationRequestDto;
import ru.practicum.gateway.request.service.PrivateRequestService;

import java.util.List;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Preserves all 17 request scenarios from the retired explore-gateway MVC tests. */
@WebMvcTest(PrivateRequestController.class)
class LegacyRequestCompatibilityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private PrivateRequestService requestService;

    @Test
    void getUserRequestsPrivate_WithValidUserId_ShouldReturnOk() throws Exception {
        when(requestService.getUserRequests(anyLong()))
                .thenReturn(List.of());

        mockMvc.perform(get("/users/1/requests"))
                .andExpect(status().isOk());

        verify(requestService, times(1)).getUserRequests(1L);
    }

    @Test
    void getUserRequestsPrivate_WithInvalidUserId_ShouldReturnBadRequest() throws Exception {

        mockMvc.perform(get("/users/0/requests"))
                .andExpect(status().isBadRequest());

        verify(requestService, never()).getUserRequests(anyLong());
    }

    @Test
    void getUserRequestsPrivate_WithNegativeUserId_ShouldReturnBadRequest() throws Exception {
        mockMvc.perform(get("/users/-1/requests"))
                .andExpect(status().isBadRequest());

        verify(requestService, never()).getUserRequests(anyLong());
    }

    @Test
    void addParticipationRequestPrivate_WithValidParams_ShouldReturnCreated() throws Exception {
        when(requestService.addParticipationRequest(anyLong(), anyLong()))
                .thenReturn(ParticipationRequestDto.builder().id(1L).event(1L).requester(1L).build());

        mockMvc.perform(post("/users/1/requests")
                        .param("eventId", "1"))
                .andExpect(status().isCreated());

        verify(requestService, times(1)).addParticipationRequest(1L, 1L);
    }

    @Test
    void addParticipationRequestPrivate_WithInvalidUserId_ShouldReturnBadRequest() throws Exception {
        mockMvc.perform(post("/users/0/requests")
                        .param("eventId", "1"))
                .andExpect(status().isBadRequest());

        verify(requestService, never()).addParticipationRequest(anyLong(), anyLong());
    }

    @Test
    void addParticipationRequestPrivate_WithInvalidEventId_ShouldReturnBadRequest() throws Exception {
        mockMvc.perform(post("/users/1/requests")
                        .param("eventId", "0"))
                .andExpect(status().isBadRequest());

        verify(requestService, never()).addParticipationRequest(anyLong(), anyLong());
    }

    @Test
    void addParticipationRequestPrivate_WithNegativeEventId_ShouldReturnBadRequest() throws Exception {
        mockMvc.perform(post("/users/1/requests")
                        .param("eventId", "-1"))
                .andExpect(status().isBadRequest());

        verify(requestService, never()).addParticipationRequest(anyLong(), anyLong());
    }

    @Test
    void addParticipationRequestPrivate_WithoutEventId_ShouldReturnBadRequest() throws Exception {
        mockMvc.perform(post("/users/1/requests"))
                .andExpect(status().isBadRequest());

        verify(requestService, never()).addParticipationRequest(anyLong(), anyLong());
    }

    @Test
    void cancelRequestPrivate_WithValidParams_ShouldReturnOk() throws Exception {
        when(requestService.cancelRequest(anyLong(), anyLong()))
                .thenReturn(ParticipationRequestDto.builder().id(1L).event(1L).requester(1L).build());

        mockMvc.perform(patch("/users/1/requests/1/cancel"))
                .andExpect(status().isOk());

        verify(requestService, times(1)).cancelRequest(1L, 1L);
    }

    @Test
    void cancelRequestPrivate_WithInvalidUserId_ShouldReturnBadRequest() throws Exception {
        mockMvc.perform(patch("/users/0/requests/1/cancel"))
                .andExpect(status().isBadRequest());

        verify(requestService, never()).cancelRequest(anyLong(), anyLong());
    }

    @Test
    void cancelRequestPrivate_WithInvalidRequestId_ShouldReturnBadRequest() throws Exception {
        mockMvc.perform(patch("/users/1/requests/0/cancel"))
                .andExpect(status().isBadRequest());

        verify(requestService, never()).cancelRequest(anyLong(), anyLong());
    }

    @Test
    void cancelRequestPrivate_WithNegativeUserId_ShouldReturnBadRequest() throws Exception {
        mockMvc.perform(patch("/users/-1/requests/1/cancel"))
                .andExpect(status().isBadRequest());

        verify(requestService, never()).cancelRequest(anyLong(), anyLong());
    }

    @Test
    void cancelRequestPrivate_WithNegativeRequestId_ShouldReturnBadRequest() throws Exception {
        mockMvc.perform(patch("/users/1/requests/-1/cancel"))
                .andExpect(status().isBadRequest());

        verify(requestService, never()).cancelRequest(anyLong(), anyLong());
    }

    @Test
    void getUserRequestsPrivate_WithNonExistentUserId_ShouldReturnNotFound() throws Exception {
        when(requestService.getUserRequests(anyLong()))
                .thenThrow(new NotFoundException("Requested object was not found"));

        mockMvc.perform(get("/users/999/requests"))
                .andExpect(status().isNotFound());

        verify(requestService, times(1)).getUserRequests(999L);
    }

    @Test
    void addParticipationRequestPrivate_WithNonExistentEventId_ShouldReturnNotFound() throws Exception {
        when(requestService.addParticipationRequest(anyLong(), anyLong()))
                .thenThrow(new NotFoundException("Requested object was not found"));

        mockMvc.perform(post("/users/1/requests")
                        .param("eventId", "999"))
                .andExpect(status().isNotFound());

        verify(requestService, times(1)).addParticipationRequest(1L, 999L);
    }

    @Test
    void cancelRequestPrivate_WithNonExistentRequestId_ShouldReturnNotFound() throws Exception {
        when(requestService.cancelRequest(anyLong(), anyLong()))
                .thenThrow(new NotFoundException("Requested object was not found"));

        mockMvc.perform(patch("/users/1/requests/999/cancel"))
                .andExpect(status().isNotFound());

        verify(requestService, times(1)).cancelRequest(1L, 999L);
    }

    @Test
    void getUserRequestsPrivate_ShouldIgnoreUnrelatedSharerHeader() throws Exception {
        when(requestService.getUserRequests(anyLong()))
                .thenReturn(List.of());

        mockMvc.perform(get("/users/1/requests")
                        .header("X-Sharer-User-Id", "999"))
                .andExpect(status().isOk());

        verify(requestService, times(1)).getUserRequests(1L);
    }
}
