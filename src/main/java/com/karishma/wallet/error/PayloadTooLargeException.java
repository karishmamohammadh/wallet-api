package com.karishma.wallet.error;

public class PayloadTooLargeException extends RuntimeException {

    public PayloadTooLargeException(int maxBytes) {
        super("The request body must not be larger than " + maxBytes + " bytes");
    }
}
