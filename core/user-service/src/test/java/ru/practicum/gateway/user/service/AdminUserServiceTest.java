package ru.practicum.gateway.user.service;

import feign.FeignException;
import feign.Request;
import feign.Response;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.practicum.contracts.UserSummary;
import ru.practicum.gateway.exception.ConflictException;
import ru.practicum.gateway.exception.NotFoundException;
import ru.practicum.gateway.exception.RemoteDependencyException;
import ru.practicum.gateway.user.client.EventCleanupClient;
import ru.practicum.gateway.user.client.RequestCleanupClient;
import ru.practicum.gateway.user.model.User;
import ru.practicum.gateway.user.repository.UserRepository;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminUserServiceTest {
    @Mock
    private UserRepository repository;
    @Mock
    private RequestCleanupClient requests;
    @Mock
    private EventCleanupClient events;
    @InjectMocks
    private AdminUserService service;

    @Test
    void internalLookupReturnsOnlyPublicSummary() {
        when(repository.findById(7L)).thenReturn(Optional.of(new User(7L, "Anna", "anna@example.com")));

        assertEquals(new UserSummary(7L, "Anna"), service.getUser(7L));
        verifyNoInteractions(requests, events);
    }

    @Test
    void internalLookupRejectsMissingUser() {
        when(repository.findById(7L)).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> service.getUser(7L));
    }

    @Test
    void deletionCleansRemoteDataBeforeDeletingUser() {
        when(repository.existsById(7L)).thenReturn(true);

        service.deleteUser(7L);

        var order = inOrder(repository, requests, events);
        order.verify(repository).existsById(7L);
        order.verify(requests).deleteByUser(7L);
        order.verify(events).deleteByInitiator(7L);
        order.verify(repository).deleteById(7L);
        order.verifyNoMoreInteractions();
    }

    @Test
    void deletionDoesNotCallDependenciesForMissingUser() {
        when(repository.existsById(7L)).thenReturn(false);

        assertThrows(NotFoundException.class, () -> service.deleteUser(7L));

        verifyNoInteractions(requests, events);
        verify(repository, never()).deleteById(anyLong());
    }

    @Test
    void requestServiceFailureStopsCascadeWithoutDeletingUser() {
        when(repository.existsById(7L)).thenReturn(true);
        doThrow(remoteError(503)).when(requests).deleteByUser(7L);

        assertThrows(RemoteDependencyException.class, () -> service.deleteUser(7L));

        verify(requests).deleteByUser(7L);
        verifyNoInteractions(events);
        verify(repository, never()).deleteById(anyLong());
    }

    @Test
    void eventServiceFailureKeepsUserAfterEarlierRemoteCleanup() {
        when(repository.existsById(7L)).thenReturn(true);
        doThrow(remoteError(503)).when(events).deleteByInitiator(7L);

        assertThrows(RemoteDependencyException.class, () -> service.deleteUser(7L));

        var order = inOrder(requests, events);
        order.verify(requests).deleteByUser(7L);
        order.verify(events).deleteByInitiator(7L);
        verify(repository, never()).deleteById(anyLong());
    }

    @Test
    void upstreamConflictIsPreservedAndLocalUserRemains() {
        when(repository.existsById(7L)).thenReturn(true);
        doThrow(remoteError(409)).when(requests).deleteByUser(7L);

        assertThrows(ConflictException.class, () -> service.deleteUser(7L));

        verifyNoInteractions(events);
        verify(repository, never()).deleteById(anyLong());
    }

    @Test
    void unexpectedCleanupNotFoundDoesNotPretendCleanupSucceeded() {
        when(repository.existsById(7L)).thenReturn(true);
        doThrow(remoteError(404)).when(requests).deleteByUser(7L);

        assertThrows(RemoteDependencyException.class, () -> service.deleteUser(7L));

        verifyNoInteractions(events);
        verify(repository, never()).deleteById(anyLong());
    }

    private static FeignException remoteError(int status) {
        Request request = Request.create(Request.HttpMethod.DELETE, "/internal/cleanup/7",
                Map.of(), null, StandardCharsets.UTF_8, null);
        return FeignException.errorStatus("cleanup", Response.builder()
                .request(request).status(status).reason("cleanup failed").headers(Map.of()).build());
    }
}
