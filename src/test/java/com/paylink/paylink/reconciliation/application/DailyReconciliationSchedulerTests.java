package com.paylink.paylink.reconciliation.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;

import com.paylink.paylink.reconciliation.api.ScheduledReconciliationUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.Scheduled;

class DailyReconciliationSchedulerTests {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(DailyReconciliationScheduler.class);

    @Test
    void schedulingIsDisabledUnlessExplicitlyEnabled() {
        contextRunner.run(context -> assertFalse(context.containsBean("dailyReconciliationScheduler")));
    }

    @Test
    void enablingSchedulingWithoutAScopedUseCaseFailsClosed() {
        contextRunner
                .withPropertyValues("paylink.reconciliation.schedule.enabled=true")
                .run(context -> assertNotNull(context.getStartupFailure()));
    }

    @Test
    void enabledSchedulerUsesCairoScheduleAndDelegatesToApplicationUseCase() throws Exception {
        var invocations = new AtomicInteger();
        contextRunner
                .withPropertyValues("paylink.reconciliation.schedule.enabled=true")
                .withBean(ScheduledReconciliationUseCase.class, () -> invocations::incrementAndGet)
                .run(context -> {
                    var scheduler = context.getBean(DailyReconciliationScheduler.class);
                    scheduler.executeDaily();
                    assertEquals(1, invocations.get());
                });

        var scheduled = DailyReconciliationScheduler.class
                .getMethod("executeDaily").getAnnotation(Scheduled.class);
        assertTrue(scheduled != null);
        assertEquals("0 0 2 * * *", scheduled.cron());
        assertEquals("Africa/Cairo", scheduled.zone());
    }
}
