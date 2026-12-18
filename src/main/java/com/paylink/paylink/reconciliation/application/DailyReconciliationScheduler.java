package com.paylink.paylink.reconciliation.application;

import com.paylink.paylink.reconciliation.api.ScheduledReconciliationUseCase;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Thin, opt-in scheduler; scope selection and reconciliation stay in the application use case. */
@Component
@ConditionalOnProperty(prefix = "paylink.reconciliation.schedule", name = "enabled", havingValue = "true")
public class DailyReconciliationScheduler {
    private final ScheduledReconciliationUseCase reconciliation;

    public DailyReconciliationScheduler(ScheduledReconciliationUseCase reconciliation) {
        this.reconciliation = reconciliation;
    }

    @Scheduled(cron = "0 0 2 * * *", zone = "Africa/Cairo")
    public void executeDaily() {
        reconciliation.executeDaily();
    }
}
