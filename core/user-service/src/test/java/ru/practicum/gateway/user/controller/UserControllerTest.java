package ru.practicum.gateway.user.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import ru.practicum.contracts.UserSummary;
import ru.practicum.gateway.exception.GlobalExceptionHandler;
import ru.practicum.gateway.exception.NotFoundException;
import ru.practicum.gateway.exception.RemoteDependencyException;
import ru.practicum.gateway.user.dto.UserDto;
import ru.practicum.gateway.user.service.AdminUserService;

import java.util.List;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class UserControllerTest {
    @Mock
    private AdminUserService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new InternalUserController(service), new AdminUserController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void internalEndpointExposesSummaryWithoutEmail() throws Exception {
        when(service.getUser(7L)).thenReturn(new UserSummary(7L, "Anna"));

        mvc.perform(get("/internal/users/7"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"id\":7,\"name\":\"Anna\"}", true))
                .andExpect(jsonPath("$.email").doesNotExist());
    }

    @Test
    void internalEndpointReturns404ForMissingUser() throws Exception {
        when(service.getUser(7L)).thenThrow(new NotFoundException("User with id=7 was not found"));

        mvc.perform(get("/internal/users/7"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value("NOT_FOUND"));
    }

    @Test
    void adminUserListKeepsOriginalContract() throws Exception {
        UserDto user = UserDto.builder().id(7L).name("Anna").email("anna@example.com").build();
        when(service.getUsers(List.of(7L), 3, 5)).thenReturn(List.of(user));

        mvc.perform(get("/admin/users").param("ids", "7").param("from", "3").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(7))
                .andExpect(jsonPath("$[0].email").value("anna@example.com"));
    }

    @Test
    void successfulAdminDeletionReturns204() throws Exception {
        mvc.perform(delete("/admin/users/7")).andExpect(status().isNoContent());

        verify(service).deleteUser(7L);
    }

    @Test
    void upstreamFailureReturns503ToAdmin() throws Exception {
        doThrow(new RemoteDependencyException("request-service is unavailable", new RuntimeException()))
                .when(service).deleteUser(7L);

        mvc.perform(delete("/admin/users/7"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("SERVICE_UNAVAILABLE"));
    }
}
