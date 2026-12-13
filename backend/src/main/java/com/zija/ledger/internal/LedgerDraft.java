package com.zija.ledger.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record LedgerDraft(String type, BigDecimal amount, String description, String category,
                          LocalDate date, String merchant, String payment, String note,
                          String tags, String receipt, UUID refundOf) {
}
