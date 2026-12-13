package com.zija.ledger.internal;

import com.zija.household.HouseholdApi;
import java.util.UUID;

public record LedgerScope(UUID householdId, UUID accountId, boolean owner) {
    static LedgerScope of(HouseholdApi.MemberInfo member) {
        return new LedgerScope(member.householdId(), member.accountId(),
                member.role() == HouseholdApi.MemberRole.OWNER);
    }

    boolean canEdit(UUID author) {
        return owner || accountId.equals(author);
    }
}
