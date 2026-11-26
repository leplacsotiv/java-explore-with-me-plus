package ru.practicum.gateway.event.client;

import feign.FeignException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import ru.practicum.contracts.UserSummary;
import ru.practicum.gateway.exception.NotFoundException;
import ru.practicum.gateway.exception.ServiceUnavailableException;

@Component
@RequiredArgsConstructor
public class UserDirectory {
    private final UserServiceClient userClient;

    public UserSummary getUser(Long userId) {
        try {
            UserSummary user = userClient.getUser(userId);
            if (user == null || !userId.equals(user.id()) || user.name() == null) {
                throw new ServiceUnavailableException("User service returned an invalid response");
            }
            return user;
        } catch (FeignException.NotFound exception) {
            throw new NotFoundException("User with id " + userId + " not found");
        } catch (FeignException exception) {
            throw new ServiceUnavailableException("User service is unavailable", exception);
        }
    }
}
