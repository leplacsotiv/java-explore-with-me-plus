package ru.practicum.gateway.user.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.practicum.contracts.UserSummary;
import ru.practicum.gateway.user.service.AdminUserService;

@RestController
@RequestMapping("/internal/users")
@RequiredArgsConstructor
public class InternalUserController {
    private final AdminUserService userService;

    @GetMapping("/{userId}")
    public UserSummary getUser(@PathVariable long userId) {
        return userService.getUser(userId);
    }
}
