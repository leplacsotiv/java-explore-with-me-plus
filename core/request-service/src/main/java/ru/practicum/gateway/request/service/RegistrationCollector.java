package ru.practicum.gateway.request.service;

import io.grpc.StatusRuntimeException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import ru.practicum.ewm.stats.proto.ActionTypeProto;
import ru.practicum.stats.client.CollectorClient;

@Component
@RequiredArgsConstructor
@Slf4j
public class RegistrationCollector {
    private final CollectorClient collectorClient;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void collect(ParticipationRegistered registration) {
        try {
            collectorClient.collect(registration.userId(), registration.eventId(), ActionTypeProto.ACTION_REGISTER);
        } catch (StatusRuntimeException exception) {
            // PostgreSQL has committed already: failed telemetry must not turn a successful request into an error.
            // This best-effort delivery can lose an action; durable delivery would need an outbox.
            log.warn("REGISTER lost after commit for user {} and event {}: {}",
                    registration.userId(), registration.eventId(), exception.getStatus());
        }
    }
}
