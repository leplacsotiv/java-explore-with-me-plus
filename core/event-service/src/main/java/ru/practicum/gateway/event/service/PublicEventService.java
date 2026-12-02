package ru.practicum.gateway.event.service;

import feign.FeignException;
import io.grpc.StatusRuntimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.practicum.ewm.stats.proto.ActionTypeProto;
import ru.practicum.ewm.stats.proto.RecommendedEventProto;
import ru.practicum.gateway.event.client.RequestServiceClient;
import ru.practicum.gateway.event.client.UserDirectory;
import ru.practicum.gateway.event.dto.EventFullDto;
import ru.practicum.gateway.event.dto.EventShortDto;
import ru.practicum.gateway.event.mapper.EventMapper;
import ru.practicum.gateway.event.model.Event;
import ru.practicum.gateway.event.model.EventState;
import ru.practicum.gateway.event.repository.EventRepository;
import ru.practicum.gateway.exception.BadRequestException;
import ru.practicum.gateway.exception.NotFoundException;
import ru.practicum.gateway.exception.ServiceUnavailableException;
import ru.practicum.gateway.util.OffsetPageRequest;
import ru.practicum.stats.client.AnalyzerClient;
import ru.practicum.stats.client.CollectorClient;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional(readOnly = true)
public class PublicEventService {
    private static final DateTimeFormatter FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private final EventRepository eventRepository;
    private final RequestCountService requestCountService;
    private final RatingService ratingService;
    private final UserDirectory userDirectory;
    private final CollectorClient collectorClient;
    private final AnalyzerClient analyzerClient;
    private final RequestServiceClient requestClient;

    public enum EventSort {
        EVENT_DATE,
        RATING
    }

    public List<EventShortDto> getEvents(
            String text,
            List<Long> categories,
            Boolean paid,
            String rangeStart,
            String rangeEnd,
            boolean onlyAvailable,
            String sort,
            int from,
            int size
    ) {
        validatePage(from, size);

        LocalDateTime start = parseDate(rangeStart, false);
        LocalDateTime end = parseDate(rangeEnd, true);

        if (start == null) {
            start = LocalDateTime.now();
        }
        if (end != null && start.isAfter(end)) {
            throw new BadRequestException("rangeStart must be before rangeEnd");
        }
        if (end == null) {
            end = LocalDateTime.of(9999, 12, 31, 23, 59, 59);
        }

        EventSort eventSort;
        try {
            eventSort = sort == null ? EventSort.EVENT_DATE : EventSort.valueOf(sort);
        } catch (IllegalArgumentException exception) {
            throw new BadRequestException("Unknown sort value: " + sort);
        }

        boolean textEmpty = text == null || text.isBlank();
        String normalizedText = textEmpty ? "" : text.toLowerCase(Locale.ROOT);
        boolean categoriesEmpty = categories == null || categories.isEmpty();
        List<Long> categoryIds = categoriesEmpty ? List.of(-1L) : categories;
        boolean paidEmpty = paid == null;
        boolean paidValue = Boolean.TRUE.equals(paid);

        Pageable pageable = eventSort == EventSort.EVENT_DATE && !onlyAvailable
                ? new OffsetPageRequest(from, size, Sort.unsorted())
                : Pageable.unpaged();

        List<Event> events = eventRepository.findPublicEvents(
                EventState.PUBLISHED,
                normalizedText,
                textEmpty,
                categoryIds,
                categoriesEmpty,
                paidValue,
                paidEmpty,
                start,
                end,
                pageable
        );

        Map<Long, Long> counts = requestCountService.load(events.stream().map(Event::getId).toList(), onlyAvailable);
        if (onlyAvailable) {
            events = events.stream()
                    .filter(event -> event.getParticipantLimit() == 0
                            || counts.getOrDefault(event.getId(), 0L) < event.getParticipantLimit())
                    .toList();
        }
        Map<Long, Double> ratings = ratingService.load(events.stream().map(Event::getId).toList());
        if (eventSort == EventSort.RATING) {
            events = events.stream()
                    .sorted(Comparator
                            .<Event>comparingDouble(event -> ratings.getOrDefault(event.getId(), 0.0))
                            .reversed()
                            .thenComparing(Event::getId))
                    .toList();
        }
        if (eventSort == EventSort.RATING || onlyAvailable) {
            events = page(events, from, size);
        }

        return events.stream()
                .map(event -> toShortDto(event, ratings.getOrDefault(event.getId(), 0.0), counts))
                .toList();
    }

    public EventFullDto getEvent(long eventId, long userId) {
        Event event = publishedEvent(eventId);
        userDirectory.getUser(userId);
        try {
            collectorClient.collect(userId, eventId, ActionTypeProto.ACTION_VIEW);
        } catch (StatusRuntimeException exception) {
            log.warn("Unable to collect VIEW for user {} and event {}: {}", userId, eventId, exception.getStatus());
        }
        double rating = ratingService.load(List.of(eventId)).getOrDefault(eventId, 0.0);
        return toFullDto(event, rating, requestCountService.load(List.of(eventId), false));
    }

    public List<EventShortDto> getRecommendations(long userId, int maxResults) {
        userDirectory.getUser(userId);
        List<RecommendedEventProto> recommendations;
        try {
            recommendations = analyzerClient.recommendations(userId, maxResults);
        } catch (StatusRuntimeException exception) {
            throw new ServiceUnavailableException("Recommendations service is unavailable", exception);
        }
        List<Long> ids = recommendations.stream().map(RecommendedEventProto::getEventId).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, Event> published = eventRepository.findAllById(ids).stream()
                .filter(event -> event.getState() == EventState.PUBLISHED)
                .collect(Collectors.toMap(Event::getId, Function.identity()));
        List<Event> ordered = ids.stream().filter(published::containsKey).map(published::get)
                .limit(maxResults).toList();
        return toShortDtos(ordered);
    }

    public void like(long eventId, long userId) {
        Event event = publishedEvent(eventId);
        userDirectory.getUser(userId);
        // There is no check-in entity: attendance means a confirmed request after the event starts.
        if (event.getEventDate().isAfter(LocalDateTime.now())) {
            throw new BadRequestException("Only attended events can be liked");
        }
        Boolean attended;
        try {
            attended = requestClient.hasAttended(userId, eventId);
        } catch (FeignException exception) {
            throw new ServiceUnavailableException("Unable to verify event attendance", exception);
        }
        if (attended == null) {
            throw new ServiceUnavailableException("Request service returned an invalid attendance response");
        }
        if (!attended) {
            throw new BadRequestException("Only attended events can be liked");
        }
        try {
            collectorClient.collect(userId, eventId, ActionTypeProto.ACTION_LIKE);
        } catch (StatusRuntimeException exception) {
            throw new ServiceUnavailableException("Unable to record event like", exception);
        }
    }

    private Event publishedEvent(long eventId) {
        return eventRepository.findByIdAndState(eventId, EventState.PUBLISHED)
                .orElseThrow(() -> new NotFoundException("Event id=" + eventId + " was not found"));
    }

    public List<EventShortDto> toShortDtos(List<Event> events) {
        Map<Long, Long> counts = requestCountService.load(events.stream().map(Event::getId).distinct().toList(), false);
        Map<Long, Double> ratings = ratingService.load(events.stream().map(Event::getId).toList());
        return events.stream()
                .map(event -> toShortDto(event, ratings.getOrDefault(event.getId(), 0.0), counts))
                .toList();
    }

    private EventShortDto toShortDto(Event event, double rating, Map<Long, Long> counts) {
        EventShortDto dto = EventMapper.toEventShortDto(event);
        dto.setConfirmedRequests(counts.getOrDefault(event.getId(), 0L));
        dto.setRating(rating);
        return dto;
    }

    private EventFullDto toFullDto(Event event, double rating, Map<Long, Long> counts) {
        EventFullDto dto = EventMapper.toEventFullDto(event);
        dto.setConfirmedRequests(counts.getOrDefault(event.getId(), 0L));
        dto.setRating(rating);
        return dto;
    }

    private LocalDateTime parseDate(String value, boolean endOfDay) {
        if (value == null) {
            return null;
        }

        try {
            return LocalDateTime.parse(value, FORMATTER);
        } catch (DateTimeParseException exception) {
            try {
                LocalDate date = LocalDate.parse(value);
                return endOfDay ? date.atTime(LocalTime.MAX) : date.atStartOfDay();
            } catch (DateTimeParseException ignored) {
                throw new BadRequestException(
                        "Invalid date format: " + value +
                                ". Expected yyyy-MM-dd or yyyy-MM-dd HH:mm:ss"
                );
            }
        }
    }

    private void validatePage(int from, int size) {
        if (from < 0 || size < 1) {
            throw new BadRequestException("from must be >= 0 and size must be > 0");
        }
    }

    private <T> List<T> page(List<T> values, int from, int size) {
        if (from >= values.size()) {
            return List.of();
        }
        return values.subList(from, (int) Math.min((long) from + size, values.size()));
    }
}
