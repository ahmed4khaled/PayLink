package com.paylink.paylink.wallet.infrastructure;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/** Composite database identity for an append-only ledger line. */
public class LedgerEntryId implements Serializable {
    private static final long serialVersionUID = 1L;

    private UUID movementId;
    private Integer lineNumber;

    public LedgerEntryId() { }

    public LedgerEntryId(UUID movementId, Integer lineNumber) {
        this.movementId = movementId;
        this.lineNumber = lineNumber;
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof LedgerEntryId that
                && Objects.equals(movementId, that.movementId) && Objects.equals(lineNumber, that.lineNumber);
    }

    @Override
    public int hashCode() {
        return Objects.hash(movementId, lineNumber);
    }
}
