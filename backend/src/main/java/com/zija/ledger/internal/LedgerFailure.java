package com.zija.ledger.internal;

import org.springframework.http.HttpStatus;

class LedgerFailure extends RuntimeException {
    final HttpStatus status;
    final String code;

    LedgerFailure(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    static LedgerFailure conflict() {
        return new LedgerFailure(HttpStatus.CONFLICT, "ledger_conflict", "账目已变更，请刷新后重试");
    }

    static LedgerFailure missing() {
        return new LedgerFailure(HttpStatus.NOT_FOUND, "ledger_not_found", "找不到这笔账目");
    }
}
