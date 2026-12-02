package ru.practicum.gateway.user.service;

import lombok.RequiredArgsConstructor;
import feign.FeignException;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.practicum.gateway.exception.ConflictException;
import ru.practicum.gateway.exception.NotFoundException;
import ru.practicum.gateway.exception.RemoteDependencyException;
import ru.practicum.contracts.UserSummary;
import ru.practicum.gateway.user.client.EventCleanupClient;
import ru.practicum.gateway.user.client.RequestCleanupClient;
import ru.practicum.gateway.user.dto.NewUserRequest;
import ru.practicum.gateway.user.dto.UserDto;
import ru.practicum.gateway.user.mapper.UserMapper;
import ru.practicum.gateway.user.model.User;
import ru.practicum.gateway.user.repository.UserRepository;
import ru.practicum.gateway.util.OffsetPageRequest;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AdminUserService {
    private final UserRepository userRepository;
    private final RequestCleanupClient requestCleanupClient;
    private final EventCleanupClient eventCleanupClient;

    public UserSummary getUser(long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User with id=" + userId + " was not found"));
        return new UserSummary(user.getId(), user.getName());
    }

    public List<UserDto> getUsers(List<Long> ids, int from, int size) {
        OffsetPageRequest pageable = new OffsetPageRequest(from, size, Sort.by("id"));
        List<User> users = ids == null || ids.isEmpty()
                ? userRepository.findAll(pageable).getContent()
                : userRepository.findAllByIdIn(ids, pageable);

        return users.stream()
                .map(UserMapper::toUserDto)
                .toList();
    }

    @Transactional
    public UserDto addUser(NewUserRequest request) {
        if (userRepository.existsByEmail(request.getEmail())) {
            throw new ConflictException("User with email='" + request.getEmail() + "' already exists");
        }

        return UserMapper.toUserDto(userRepository.save(UserMapper.toEntity(request)));
    }

    @Transactional
    public void deleteUser(long userId) {
        if (!userRepository.existsById(userId)) {
            throw new NotFoundException("User with id=" + userId + " was not found");
        }
        // Remote commits cannot be rolled back by this local transaction. Cleanup endpoints
        // are idempotent so a caller can repeat DELETE after a partially completed cascade.
        cleanUp("request-service", () -> requestCleanupClient.deleteByUser(userId));
        cleanUp("event-service", () -> eventCleanupClient.deleteByInitiator(userId));
        userRepository.deleteById(userId);
    }

    private void cleanUp(String service, Runnable operation) {
        try {
            operation.run();
        } catch (FeignException exception) {
            if (exception.status() == 409) {
                throw new ConflictException(service + " rejected dependent data cleanup");
            }
            // Even 404 is a dependency failure: an idempotent cleanup must return 204
            // for an empty result. Do not delete the local user after an unexpected reply.
            throw new RemoteDependencyException(service + " could not complete dependent data cleanup", exception);
        }
    }
}
