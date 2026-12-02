package ru.practicum.gateway.request.service;

import io.grpc.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import ru.practicum.ewm.stats.proto.ActionTypeProto;
import ru.practicum.stats.client.CollectorClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = RegistrationCollectorTest.Config.class)
class RegistrationCollectorTest {
    @Autowired
    private CollectorClient collector;
    @Autowired
    private ApplicationEventPublisher publisher;
    @Autowired
    private TestTransactionManager manager;

    @BeforeEach
    void resetState() {
        reset(collector);
        manager.committed = false;
        manager.failCommit = false;
    }

    @Test
    void registerIsSentOnlyAfterSuccessfulCommit() {
        doAnswer(call -> {
            assertTrue(manager.committed);
            return null;
        }).when(collector).collect(7L, 1L, ActionTypeProto.ACTION_REGISTER);

        new TransactionTemplate(manager).executeWithoutResult(status -> {
            publisher.publishEvent(new ParticipationRegistered(7, 1));
            verifyNoInteractions(collector);
        });

        verify(collector).collect(7L, 1L, ActionTypeProto.ACTION_REGISTER);
    }

    @Test
    void rolledBackRequestDoesNotProduceInteraction() {
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            publisher.publishEvent(new ParticipationRegistered(7, 1));
            status.setRollbackOnly();
        });

        assertFalse(manager.committed);
        verifyNoInteractions(collector);
    }

    @Test
    void commitFailureDoesNotPublishRegistration() {
        manager.failCommit = true;

        assertThrows(TransactionSystemException.class, () -> new TransactionTemplate(manager)
                .executeWithoutResult(status -> publisher.publishEvent(new ParticipationRegistered(7, 1))));

        assertFalse(manager.committed);
        verifyNoInteractions(collector);
    }

    @Test
    void noTransactionDoesNotCreateFalseSuccessfulRegistration() {
        publisher.publishEvent(new ParticipationRegistered(7, 1));

        verifyNoInteractions(collector);
    }

    @Test
    void collectorFailureCannotChangeCommittedRequestIntoFailure() {
        doThrow(Status.UNAVAILABLE.asRuntimeException()).when(collector)
                .collect(7L, 1L, ActionTypeProto.ACTION_REGISTER);

        assertDoesNotThrow(() -> new TransactionTemplate(manager).executeWithoutResult(status ->
                publisher.publishEvent(new ParticipationRegistered(7, 1))));

        assertTrue(manager.committed);
        verify(collector).collect(7L, 1L, ActionTypeProto.ACTION_REGISTER);
    }

    @Configuration
    @EnableTransactionManagement
    static class Config {
        @Bean
        CollectorClient collector() {
            return mock(CollectorClient.class);
        }

        @Bean
        RegistrationCollector registrationCollector(CollectorClient collector) {
            return new RegistrationCollector(collector);
        }

        @Bean
        TestTransactionManager transactionManager() {
            return new TestTransactionManager();
        }
    }

    static class TestTransactionManager extends AbstractPlatformTransactionManager {
        private boolean committed;
        private boolean failCommit;

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            // No database is needed to exercise Spring's transaction event synchronization.
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            if (failCommit) {
                throw new TransactionSystemException("Database commit failed");
            }
            committed = true;
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            committed = false;
        }
    }
}
