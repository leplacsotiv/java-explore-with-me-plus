package ru.practicum.contracts;

public record EventParticipation(Long id, Long initiatorId, String state,
                                 Integer participantLimit, Boolean requestModeration) {
}
