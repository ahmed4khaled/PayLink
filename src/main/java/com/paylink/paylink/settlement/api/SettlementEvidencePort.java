package com.paylink.paylink.settlement.api;

import java.util.List;

import com.paylink.paylink.settlement.api.SettlementPort.FileEvidence;
import com.paylink.paylink.settlement.api.SettlementPort.SettlementFileId;

/** Reconciliation-facing read and monotonic processing-status contract for accepted source evidence. */
public interface SettlementEvidencePort {
    FileEvidence getFile(SettlementFileId fileId, String providerCode);

    void markReconciled(List<SettlementFileId> fileIds);
}
