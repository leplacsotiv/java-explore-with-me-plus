package ru.practicum.gateway.request.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;
import ru.practicum.gateway.request.service.PrivateRequestService;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(InternalRequestController.class)
class InternalRequestControllerTest {
    @Autowired
    private MockMvc mvc;
    @MockBean
    private PrivateRequestService service;

    @Test
    void attendanceReturnsBooleanContract() throws Exception {
        when(service.hasAttended(7L, 1L)).thenReturn(true);
        mvc.perform(get("/internal/requests/attended").param("userId", "7").param("eventId", "1"))
                .andExpect(status().isOk()).andExpect(content().string("true"));
    }

    @Test
    void attendanceValidatesBothIds() throws Exception {
        mvc.perform(get("/internal/requests/attended").param("userId", "0").param("eventId", "1"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/internal/requests/attended").param("userId", "7").param("eventId", "0"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
}
