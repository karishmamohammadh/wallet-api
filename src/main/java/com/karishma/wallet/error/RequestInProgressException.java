package com.karishma.wallet.error;

public class RequestInProgressException extends RuntimeException {

    public RequestInProgressException() {
        super("A request with this Idempotency-Key is still being processed, please try again");
    }
}
