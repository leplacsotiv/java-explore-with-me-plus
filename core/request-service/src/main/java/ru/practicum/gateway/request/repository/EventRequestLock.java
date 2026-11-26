package ru.practicum.gateway.request.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
public class EventRequestLock {
    private final JdbcTemplate jdbcTemplate;

    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(Long eventId) {
        jdbcTemplate.update("INSERT INTO event_request_locks(event_id) VALUES (?) ON CONFLICT DO NOTHING", eventId);
        jdbcTemplate.queryForObject("SELECT event_id FROM event_request_locks WHERE event_id = ? FOR UPDATE",
                Long.class, eventId);
    }
}
