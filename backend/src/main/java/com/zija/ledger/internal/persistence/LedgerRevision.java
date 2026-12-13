package com.zija.ledger.internal.persistence;

import com.zija.ledger.internal.LedgerDraft;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record LedgerRevision(UUID id, int version, UUID householdId, String book, UUID accountId,
                             UUID batchId, String requestHash, int batchIndex, UUID actorId, String action,
                             Instant at, String type, BigDecimal amount, String description, String category,
                             LocalDate date, String merchant, String payment, String note, String tags,
                             String receipt, UUID refundOf, boolean hasReceipt) {
    public boolean deleted() {
        return "DELETE".equals(action) || "UNDO".equals(action);
    }

    public LedgerDraft draft() {
        return new LedgerDraft(type, amount, description, category, date, merchant, payment, note, tags,
                receipt, refundOf);
    }
}
