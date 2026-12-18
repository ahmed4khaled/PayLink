package com.paylink.paylink.payments.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

@Entity
@Table(name = "status_inquiry_attempts")
public class StatusInquiryAttemptEntity {
    @EmbeddedId
    private Id id;

    @Column(name = "due_at", nullable = false)
    private Instant dueAt;

    @Column(name = "lease_until")
    private Instant leaseUntil;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", length = 24)
    private Outcome outcome;

    @Column(name = "reason_code", length = 64)
    private String reasonCode;

    @Column(name = "evidence_ref", length = 128)
    private String evidenceRef;

    protected StatusInquiryAttemptEntity() {
    }

    StatusInquiryAttemptEntity(UUID paymentId, int attemptNo, Instant dueAt) {
        this.id = new Id(paymentId, attemptNo);
        this.dueAt = Objects.requireNonNull(dueAt);
    }

    static List<StatusInquiryAttemptEntity> schedule(UUID paymentId, Instant anchor) {
        return List.of(new StatusInquiryAttemptEntity(paymentId, 1, anchor.plusSeconds(60)),
                new StatusInquiryAttemptEntity(paymentId, 2, anchor.plusSeconds(300)),
                new StatusInquiryAttemptEntity(paymentId, 3, anchor.plusSeconds(900)));
    }

    void claim(Instant now, Instant lease) {
        startedAt = Objects.requireNonNull(now);
        leaseUntil = Objects.requireNonNull(lease);
    }

    void finish(Instant now, Outcome result, String reason, String evidence) {
        finishedAt = Objects.requireNonNull(now);
        outcome = Objects.requireNonNull(result);
        reasonCode = Objects.requireNonNull(reason);
        evidenceRef = evidence;
    }

    Id id() { return id; }
    Instant dueAt() { return dueAt; }
    Instant leaseUntil() { return leaseUntil; }
    Instant startedAt() { return startedAt; }
    Instant finishedAt() { return finishedAt; }
    boolean hasActiveLease(Instant now) {
        return startedAt != null && finishedAt == null && leaseUntil != null && leaseUntil.isAfter(now);
    }

    public enum Outcome { CONFIRMED, DEFINITIVELY_FAILED, PENDING, UNCERTAIN }

    @Embeddable
    public record Id(@Column(name = "payment_id") UUID paymentId,
            @Column(name = "attempt_no") int attemptNo) {
    }
}
