package com.karishma.wallet.error;

public class SameWalletTransferException extends RuntimeException {

    public SameWalletTransferException() {
        super("Cannot transfer to the same wallet");
    }
}
