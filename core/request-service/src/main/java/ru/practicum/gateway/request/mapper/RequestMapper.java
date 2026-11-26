package ru.practicum.gateway.request.mapper;

import ru.practicum.gateway.request.dto.ParticipationRequestDto;
import ru.practicum.gateway.request.model.ParticipationRequest;

import java.util.List;

public class RequestMapper {

    public static ParticipationRequestDto toParticipationRequestDto(ParticipationRequest request) {
        return ParticipationRequestDto.builder()
                .id(request.getId())
                .created(request.getCreated())
                .event(request.getEventId())
                .requester(request.getRequesterId())
                .status(request.getStatus())
                .build();
    }

    public static List<ParticipationRequestDto> toDtoList(List<ParticipationRequest> requests) {
        return requests.stream().map(RequestMapper::toParticipationRequestDto).toList();
    }
}
