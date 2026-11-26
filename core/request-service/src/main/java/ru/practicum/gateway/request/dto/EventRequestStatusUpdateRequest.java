package ru.practicum.gateway.request.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class EventRequestStatusUpdateRequest {
    @NotEmpty(message = "Request IDs cannot be empty")
    private List<@NotNull @Positive Long> requestIds;

    @NotNull(message = "Status cannot be null")
    private String status;
}
