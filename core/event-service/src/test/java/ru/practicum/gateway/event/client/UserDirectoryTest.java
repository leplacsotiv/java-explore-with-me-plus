package ru.practicum.gateway.event.client;

import feign.FeignException;
import feign.Request;
import feign.Response;
import org.junit.jupiter.api.Test;
import ru.practicum.contracts.UserSummary;
import ru.practicum.gateway.exception.NotFoundException;
import ru.practicum.gateway.exception.ServiceUnavailableException;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserDirectoryTest {
    private final UserServiceClient client = mock(UserServiceClient.class);
    private final UserDirectory directory = new UserDirectory(client);

    @Test
    void preservesAuthoritativeUserSnapshot() {
        when(client.getUser(5L)).thenReturn(new UserSummary(5L, "Иван"));

        assertEquals(new UserSummary(5L, "Иван"), directory.getUser(5L));
    }

    @Test
    void mapsUser404ToNotFound() {
        when(client.getUser(5L)).thenThrow(failure(404));

        assertThrows(NotFoundException.class, () -> directory.getUser(5L));
    }

    @Test
    void mapsFailureToUnavailableInsteadOfMissingUser() {
        when(client.getUser(5L)).thenThrow(failure(503));

        assertThrows(ServiceUnavailableException.class, () -> directory.getUser(5L));
    }

    @Test
    void refusesMalformedResponse() {
        when(client.getUser(5L)).thenReturn(new UserSummary(6L, "Different user"));

        assertThrows(ServiceUnavailableException.class, () -> directory.getUser(5L));
    }

    private FeignException failure(int status) {
        Request request = Request.create(Request.HttpMethod.GET, "/internal/users/5", Map.of(),
                null, StandardCharsets.UTF_8, null);
        return FeignException.errorStatus("getUser", Response.builder().status(status)
                .reason("Failed").request(request).build());
    }
}
