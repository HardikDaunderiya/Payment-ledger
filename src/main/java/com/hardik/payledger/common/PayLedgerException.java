package com.hardik.payledger.common;

public class PayLedgerException extends RuntimeException {

    private final ErrorCode code;

    public PayLedgerException(ErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    public ErrorCode getCode() {
        return code;
    }
}
