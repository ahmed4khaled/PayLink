package com.paylink.paylink.payments.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.paylink.paylink.payments.api.PaymentUseCases.OutcomeDisposition;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class PaymentRecoveryWorkerTests {
    @Test
    void eachOutcomeDispositionHasAccurateSanitizedRecoveryLogging() {
        var logger = (Logger) LoggerFactory.getLogger(PaymentRecoveryWorker.class);
        var priorLevel = logger.getLevel();
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(appender);
        try {
            for (var disposition : OutcomeDisposition.values()) {
                PaymentRecoveryWorker.logOutcomeDisposition(logger, "payment-123", 2, disposition);
            }

            var messages = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
            assertTrue(messages.stream().anyMatch(message -> message.contains("inquiry applied")));
            assertTrue(messages.stream().anyMatch(message -> message.contains("inquiry duplicate")));
            assertTrue(messages.stream().anyMatch(message -> message.contains("inquiry made no change")));
            assertTrue(messages.stream().anyMatch(message -> message.contains("inquiry evidence rejected")));
            assertFalse(messages.stream().anyMatch(message -> message.contains("recorded")));
            assertFalse(messages.stream().anyMatch(message -> message.contains("reasonCode")
                    || message.contains("provider-sensitive")));
            assertEquals(4, messages.size());
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(priorLevel);
            appender.stop();
        }
    }
}
