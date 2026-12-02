package ru.practicum.gateway.event.repository;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.practicum.gateway.event.model.Event;
import ru.practicum.gateway.event.model.EventState;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface EventRepository extends JpaRepository<Event, Long>, JpaSpecificationExecutor<Event> {

    List<Event> findAllByInitiatorId(Long userId, Pageable pageable);

    Optional<Event> findByIdAndInitiatorId(Long eventId, Long userId);

    @Query("SELECT e.id FROM Event e WHERE e.initiatorId = :userId ORDER BY e.id")
    List<Long> findIdsByInitiatorId(@Param("userId") Long userId);

    List<Event> findAllByState(EventState state);

    Optional<Event> findByIdAndState(Long id, EventState state);

    boolean existsByCategoryId(Long categoryId);

    @Query("""
            SELECT e
            FROM Event e
            WHERE e.state = :state
              AND (
                  :textEmpty = TRUE
                  OR LOWER(e.annotation) LIKE CONCAT('%', :text, '%')
                  OR LOWER(e.description) LIKE CONCAT('%', :text, '%')
              )
              AND (
                  :categoriesEmpty = TRUE
                  OR e.category.id IN :categories
              )
              AND (:paidEmpty = TRUE OR e.paid = :paid)
              AND e.eventDate >= :start
              AND e.eventDate <= :end
            ORDER BY e.eventDate ASC, e.id ASC
            """)
    List<Event> findPublicEvents(
            @Param("state") EventState state,
            @Param("text") String text,
            @Param("textEmpty") boolean textEmpty,
            @Param("categories") List<Long> categories,
            @Param("categoriesEmpty") boolean categoriesEmpty,
            @Param("paid") boolean paid,
            @Param("paidEmpty") boolean paidEmpty,
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end,
            Pageable pageable
    );
}
