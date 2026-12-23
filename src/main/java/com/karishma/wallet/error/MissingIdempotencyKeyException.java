package com.karishma.wallet.error;

public class MissingIdempotencyKeyException extends RuntimeException {

    public MissingIdempotencyKeyException() {
        super("The Idempotency-Key header is required");
    }
}
