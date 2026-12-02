package ru.practicum.gateway.request.controller;

import feign.FeignException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;
import ru.practicum.gateway.request.service.PrivateRequestService;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(PrivateRequestController.class)
class UpstreamFailureControllerTest {
    @Autowired
    private MockMvc mockMvc;
    @MockBean
    private PrivateRequestService requestService;

    @ParameterizedTest
    @CsvSource({"404,404,NOT_FOUND", "503,503,SERVICE_UNAVAILABLE", "500,503,SERVICE_UNAVAILABLE",
            "-1,503,SERVICE_UNAVAILABLE"})
    void upstreamMissingAndUnavailableHaveDifferentStatus(int upstreamStatus, int expectedStatus,
                                                        String expectedApiStatus) throws Exception {
        FeignException upstream = mock(FeignException.class);
        when(upstream.status()).thenReturn(upstreamStatus);
        when(requestService.addParticipationRequest(2L, 1L)).thenThrow(upstream);

        mockMvc.perform(post("/users/2/requests").param("eventId", "1"))
                .andExpect(status().is(expectedStatus))
                .andExpect(jsonPath("$.status").value(expectedApiStatus));
    }
}
