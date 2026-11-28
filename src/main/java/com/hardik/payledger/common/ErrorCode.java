package com.hardik.payledger.common;

import org.springframework.http.HttpStatus;

public enum ErrorCode {

    INSUFFICIENT_FUNDS(HttpStatus.UNPROCESSABLE_ENTITY),
    ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND),
    TRANSACTION_NOT_FOUND(HttpStatus.NOT_FOUND),
    CURRENCY_MISMATCH(HttpStatus.UNPROCESSABLE_ENTITY),
    IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT),
    /** Another request with the same Idempotency-Key is still running. Retry shortly. */
    IDEMPOTENCY_IN_PROGRESS(HttpStatus.CONFLICT),
    INVALID_STATE(HttpStatus.CONFLICT),
    /** Lost an optimistic-lock race on every retry. Safe to retry with the same Idempotency-Key. */
    CONCURRENT_MODIFICATION(HttpStatus.CONFLICT),
    UNBALANCED_LEDGER(HttpStatus.INTERNAL_SERVER_ERROR),
    ACCOUNT_ALREADY_EXISTS(HttpStatus.CONFLICT),
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST),

    // Framework-level request errors (unknown route, wrong method, bad content type).
    NOT_FOUND(HttpStatus.NOT_FOUND),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE),

    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR);

    private final HttpStatus status;

    ErrorCode(HttpStatus status) {
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
