package com.zija.ledger.internal.persistence;

import com.zija.ledger.internal.LedgerScope;
import org.apache.ibatis.annotations.Mapper;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Mapper
public interface LedgerMapper {
    record Setting(String kind, String name, String value) {}

    Long lock(UUID householdId);
    List<LedgerRevision> range(LedgerScope scope, String book, LocalDate from, LocalDate to);
    List<LedgerRevision> history(LedgerScope scope, UUID id);
    List<LedgerRevision> batch(LedgerScope scope, UUID batchId, boolean original);
    boolean duplicate(LedgerScope scope, LedgerRevision row);
    java.math.BigDecimal refunded(LedgerScope scope, UUID original, UUID exclude);
    void append(LedgerRevision row);
    List<Setting> settings(LedgerScope scope, String book);
    void set(UUID householdId, UUID scopeId, String book, String kind, String name, String value);
    void removeRule(LedgerScope scope, String book, String name);
}
