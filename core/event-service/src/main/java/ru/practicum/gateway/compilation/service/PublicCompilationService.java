package ru.practicum.gateway.compilation.service;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.practicum.gateway.compilation.dto.CompilationDto;
import ru.practicum.gateway.event.service.PublicEventService;
import ru.practicum.gateway.exception.NotFoundException;
import ru.practicum.gateway.compilation.model.Compilation;
import ru.practicum.gateway.event.model.EventState;
import ru.practicum.gateway.compilation.repository.CompilationRepository;
import ru.practicum.gateway.util.OffsetPageRequest;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import ru.practicum.gateway.event.dto.EventShortDto;
import ru.practicum.gateway.event.model.Event;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PublicCompilationService {
    private final CompilationRepository compilationRepository;
    private final PublicEventService eventService;

    public List<CompilationDto> getCompilations(Boolean pinned, int from, int size) {
        OffsetPageRequest page = new OffsetPageRequest(from, size, Sort.by("id"));
        Page<Compilation> compilations = pinned == null
                ? compilationRepository.findAll(page)
                : compilationRepository.findByPinned(pinned, page);
        return toDtos(compilations.getContent());
    }

    public CompilationDto getCompilation(long compilationId) {
        Compilation compilation = compilationRepository.findById(compilationId)
                .orElseThrow(() -> new NotFoundException("Compilation id=" + compilationId + " was not found"));
        return toDtos(List.of(compilation)).getFirst();
    }

    private List<CompilationDto> toDtos(List<Compilation> compilations) {
        List<Event> events = compilations.stream()
                .flatMap(compilation -> compilation.getEvents().stream())
                .filter(event -> event.getState() == EventState.PUBLISHED)
                .collect(Collectors.toMap(Event::getId, Function.identity(), (first, duplicate) -> first))
                .values().stream().toList();
        Map<Long, EventShortDto> summaries = eventService.toShortDtos(events).stream()
                .collect(Collectors.toMap(EventShortDto::getId, Function.identity()));
        return compilations.stream()
                .map(compilation -> new CompilationDto(
                        compilation.getId(),
                        compilation.getEvents().stream()
                                .filter(event -> event.getState() == EventState.PUBLISHED)
                                .map(event -> summaries.get(event.getId()))
                                .toList(),
                        compilation.getPinned(),
                        compilation.getTitle()))
                .toList();
    }
}
