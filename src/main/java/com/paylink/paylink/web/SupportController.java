package com.paylink.paylink.web;

import java.util.List;
import java.util.UUID;

import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.payments.domain.SupportHistory;
import com.paylink.paylink.reconciliation.application.ReportQuery;
import com.paylink.paylink.web.security.AuthenticatedSessionContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SupportController {
    private final SupportHistory history;
    private final ReportQuery reports;

    public SupportController(SupportHistory history, ReportQuery reports) {
        this.history = history;
        this.reports = reports;
    }

    @GetMapping("/api/v1/support/payments/{reference}/history")
    public List<SupportHistory.Transition> history(@PathVariable String reference) {
        return history.find(new PaymentReference(reference), AuthenticatedSessionContext.actor());
    }

    @GetMapping("/api/v1/support/reconciliation/{runId}/differences")
    public List<ReportQuery.Difference> differences(@PathVariable UUID runId) {
        return reports.differences(runId, AuthenticatedSessionContext.actor());
    }
}
