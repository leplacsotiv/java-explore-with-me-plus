package ru.practicum.gateway.event.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import ru.practicum.gateway.util.OffsetPageRequest;
import ru.practicum.contracts.UserSummary;
import ru.practicum.gateway.event.client.UserDirectory;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.practicum.gateway.category.model.Category;
import ru.practicum.gateway.category.repository.CategoryRepository;
import ru.practicum.gateway.event.dto.*;
import ru.practicum.gateway.event.mapper.EventMapper;
import ru.practicum.gateway.event.model.Event;
import ru.practicum.gateway.event.model.EventState;
import ru.practicum.gateway.event.repository.EventRepository;
import ru.practicum.gateway.exception.BadRequestException;
import ru.practicum.gateway.exception.ConflictException;
import ru.practicum.gateway.exception.NotFoundException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@Slf4j
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PrivateEventService {

    private final EventRepository eventRepository;
    private final UserDirectory userDirectory;
    private final CategoryRepository categoryRepository;
    private final RequestCountService requestCountService;
    private final RatingService ratingService;

    /**
     * Получение событий, добавленных текущим пользователем
     */
    public List<EventShortDto> getEvents(Long userId, int from, int size) {
        log.info("Getting events for user with id: {}", userId);

        checkUserExists(userId);

        Pageable pageable = new OffsetPageRequest(from, size, Sort.by("id"));
        List<Event> events = eventRepository.findAllByInitiatorId(userId, pageable);
        Map<Long, Long> confirmedRequests = requestCountService.load(events.stream().map(Event::getId).toList(), false);

        Map<Long, Double> ratings = ratingService.load(events.stream().map(Event::getId).toList());
        return events.stream()
                .map(event -> {
                    EventShortDto dto = EventMapper.toEventShortDto(event);
                    dto.setConfirmedRequests(confirmedRequests.getOrDefault(event.getId(), 0L));
                    dto.setRating(ratings.getOrDefault(event.getId(), 0.0));
                    return dto;
                })
                .collect(Collectors.toList());
    }

    /**
     * Добавление нового события
     */
    @Transactional
    public EventFullDto createEvent(Long userId, NewEventDto newEventDto) {
        log.info("Creating new event for user: {}", userId);

        UserSummary initiator = checkUserExists(userId);
        Category category = checkCategoryExists(newEventDto.getCategory());


        if (newEventDto.getEventDate().isBefore(LocalDateTime.now().plusHours(2))) {
            throw new BadRequestException("Event date must be at least 2 hours from now");
        }

        Event event = EventMapper.toEntity(newEventDto, category, initiator);
        Event saved = eventRepository.save(event);

        log.info("Event created with id: {}", saved.getId());
        return EventMapper.toEventFullDto(saved);
    }

    /**
     * Получение полной информации о событии по его id
     */
    public EventFullDto getEventById(Long userId, Long eventId) {
        log.info("Getting event {} for user {}", eventId, userId);

        checkUserExists(userId);

        Event event = eventRepository.findByIdAndInitiatorId(eventId, userId)
                .orElseThrow(() -> new NotFoundException("Event with id " + eventId + " not found"));

        long confirmedRequests = requestCountService.load(List.of(eventId), false).getOrDefault(eventId, 0L);
        EventFullDto dto = EventMapper.toEventFullDto(event);
        dto.setConfirmedRequests(confirmedRequests);
        dto.setRating(ratingService.load(List.of(eventId)).getOrDefault(eventId, 0.0));

        return dto;
    }

    /**
     * Изменение события добавленного текущим пользователем
     */
    @Transactional
    public EventFullDto updateEvent(Long userId, Long eventId, UpdateEventUserRequest updateRequest) {
        log.info("Updating event {} for user {}", eventId, userId);

        checkUserExists(userId);

        Event event = eventRepository.findByIdAndInitiatorId(eventId, userId)
                .orElseThrow(() -> new NotFoundException("Event with id " + eventId + " not found"));


        if (event.getState() != EventState.PENDING && event.getState() != EventState.CANCELED) {
            throw new ConflictException("Only pending or canceled events can be changed");
        }


        if (updateRequest.getStateAction() != null) {
            switch (updateRequest.getStateAction()) {
                case "SEND_TO_REVIEW":
                    event.setState(EventState.PENDING);
                    break;
                case "CANCEL_REVIEW":
                    event.setState(EventState.CANCELED);
                    break;
                default:
                    throw new BadRequestException("Unknown state action: " + updateRequest.getStateAction());
            }
        }


        Category category = null;
        if (updateRequest.getCategory() != null) {
            category = categoryRepository.findById(updateRequest.getCategory())
                    .orElseThrow(() -> new NotFoundException("Category with id " + updateRequest.getCategory() + " not found"));
        }


        EventMapper.updateEventFromRequest(event, updateRequest, category);


        if (event.getEventDate().isBefore(LocalDateTime.now().plusHours(2))) {
            throw new BadRequestException("Event date must be at least 2 hours from now");
        }

        Event updated = eventRepository.save(event);
        log.info("Event {} updated", eventId);

        long confirmedRequests = requestCountService.load(List.of(eventId), false).getOrDefault(eventId, 0L);
        EventFullDto dto = EventMapper.toEventFullDto(updated);
        dto.setConfirmedRequests(confirmedRequests);
        dto.setRating(ratingService.load(List.of(eventId)).getOrDefault(eventId, 0.0));

        return dto;
    }

    private UserSummary checkUserExists(Long userId) {
        return userDirectory.getUser(userId);
    }

    private Category checkCategoryExists(Long categoryId) {
        return categoryRepository.findById(categoryId)
                .orElseThrow(() -> new NotFoundException("Category with id " + categoryId + " not found"));
    }
}
