package com.bofa.payments.core;

/**
 * A business rejection from core-banking (NSF, LIMIT_EXCEEDED, ACCOUNT_NOT_FOUND, DUPLICATE).
 */
public class CoreBankingException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int httpStatus;
    private final String code;
    private final String transferId;

    public CoreBankingException(int httpStatus, String code, String message) {
        this(httpStatus, code, message, null);
    }

    public CoreBankingException(int httpStatus, String code, String message, String transferId) {
        super(code + ": " + message);
        this.httpStatus = httpStatus;
        this.code = code;
        this.transferId = transferId;
    }

    public int getHttpStatus() { return httpStatus; }

    public String getCode() { return code; }

    /** Original transfer on a {@code DUPLICATE} replay; null otherwise. */
    public String getTransferId() { return transferId; }
}
