package com.karishma.wallet.error;

public class InsufficientFundsException extends RuntimeException {

    public InsufficientFundsException(long balance, long requested) {
        super("Insufficient funds: balance " + balance + ", requested " + requested);
    }
}
