package com.paylink.paylink.reconciliation.api;

/** Application boundary for resolving the explicitly approved daily reconciliation scope. */
@FunctionalInterface
public interface ScheduledReconciliationUseCase {
    /**
     * Executes the current daily scope. Implementations must use deterministic run keys and
     * persisted reconciliation results so concurrent or repeated invocations are idempotent.
     */
    void executeDaily();
}
