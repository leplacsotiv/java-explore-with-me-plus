package ru.practicum.gateway.request.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.query.Param;
import ru.practicum.gateway.request.model.ParticipationRequest;
import ru.practicum.gateway.request.model.RequestStatus;

import java.util.List;
import java.util.Optional;

public interface ParticipationRequestRepository extends JpaRepository<ParticipationRequest, Long> {

    List<ParticipationRequest> findAllByRequesterId(Long userId);

    List<ParticipationRequest> findAllByEventId(Long eventId);

    Optional<ParticipationRequest> findByIdAndRequesterId(Long requestId, Long userId);

    boolean existsByEventIdAndRequesterId(Long eventId, Long userId);

    boolean existsByEventIdAndRequesterIdAndStatus(Long eventId, Long userId, RequestStatus status);

    long countByEventIdAndStatus(Long eventId, RequestStatus status);

    @Query("""
            SELECT r.eventId AS eventId,
                   COUNT(r.id) AS confirmedRequests
            FROM ParticipationRequest r
            WHERE r.eventId IN :eventIds
              AND r.status = :status
            GROUP BY r.eventId
            """)
    List<EventRequestsCount> countByEventIdsAndStatus(
            @Param("eventIds") List<Long> eventIds,
            @Param("status") RequestStatus status
    );

    @Query("SELECT r.eventId FROM ParticipationRequest r WHERE r.id = :requestId AND r.requesterId = :userId")
    Optional<Long> findEventId(@Param("requestId") Long requestId, @Param("userId") Long userId);

    @Query("SELECT DISTINCT r.eventId FROM ParticipationRequest r WHERE r.requesterId = :userId ORDER BY r.eventId")
    List<Long> findEventIdsByRequesterId(@Param("userId") Long userId);

    @Modifying
    @Query("DELETE FROM ParticipationRequest r WHERE r.eventId IN :eventIds")
    void deleteByEventIds(@Param("eventIds") List<Long> eventIds);

    @Modifying
    @Query("DELETE FROM ParticipationRequest r WHERE r.requesterId = :userId")
    void deleteByRequesterId(@Param("userId") Long userId);
}

