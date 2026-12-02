package ru.practicum.gateway.request.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import ru.practicum.gateway.request.dto.EventRequestStatusUpdateRequest;
import ru.practicum.gateway.request.dto.EventRequestStatusUpdateResult;
import ru.practicum.gateway.request.dto.ParticipationRequestDto;
import ru.practicum.gateway.request.model.RequestStatus;
import ru.practicum.gateway.request.service.PrivateRequestService;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(EventRequestController.class)
class EventRequestControllerTest {
    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @MockBean
    private PrivateRequestService requestService;

    private ParticipationRequestDto participationRequestDto;
    private EventRequestStatusUpdateRequest statusUpdateRequest;

    @BeforeEach
    void setUp() {
        participationRequestDto = ParticipationRequestDto.builder()
                .id(1L)
                .created(LocalDateTime.now())
                .event(1L)
                .requester(2L)
                .status(RequestStatus.PENDING)
                .build();
        statusUpdateRequest = EventRequestStatusUpdateRequest.builder()
                .requestIds(List.of(1L, 2L))
                .status("CONFIRMED")
                .build();
    }

    @Test
    void getEventParticipants_ShouldReturnListOfRequests() throws Exception {
        List<ParticipationRequestDto> requests = List.of(participationRequestDto);
        when(requestService.getEventParticipants(anyLong(), anyLong())).thenReturn(requests);

        mockMvc.perform(get("/users/1/events/1/requests"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1L))
                .andExpect(jsonPath("$[0].event").value(1L))
                .andExpect(jsonPath("$[0].requester").value(2L))
                .andExpect(jsonPath("$[0].status").value("PENDING"));

        verify(requestService, times(1)).getEventParticipants(eq(1L), eq(1L));
    }

    @Test
    void getEventParticipants_WithNoRequests_ShouldReturnEmptyList() throws Exception {
        when(requestService.getEventParticipants(anyLong(), anyLong())).thenReturn(List.of());

        mockMvc.perform(get("/users/1/events/1/requests"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$").isEmpty());

        verify(requestService, times(1)).getEventParticipants(eq(1L), eq(1L));
    }

    @Test
    void changeRequestStatus_ShouldReturnUpdatedRequests() throws Exception {
        EventRequestStatusUpdateResult result = EventRequestStatusUpdateResult.builder()
                .confirmedRequests(List.of(participationRequestDto))
                .rejectedRequests(List.of())
                .build();

        when(requestService.changeRequestStatus(anyLong(), anyLong(), any(EventRequestStatusUpdateRequest.class)))
                .thenReturn(result);

        mockMvc.perform(patch("/users/1/events/1/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(statusUpdateRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.confirmedRequests[0].id").value(1L))
                .andExpect(jsonPath("$.confirmedRequests[0].status").value("PENDING"));

        verify(requestService, times(1)).changeRequestStatus(eq(1L), eq(1L), any(EventRequestStatusUpdateRequest.class));
    }

    @Test
    void changeRequestStatusRejectsMissingAndNonPositiveRequestIds() throws Exception {
        for (String body : List.of("{\"status\":\"CONFIRMED\",\"requestIds\":[]}",
                "{\"status\":\"CONFIRMED\",\"requestIds\":[null]}",
                "{\"status\":\"CONFIRMED\",\"requestIds\":[0]}")) {
            mockMvc.perform(patch("/users/1/events/1/requests")
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }

        verifyNoInteractions(requestService);
    }
}
