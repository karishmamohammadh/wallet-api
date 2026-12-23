package com.karishma.wallet.wallet.dto;

import com.karishma.wallet.wallet.Wallet;
import java.time.Instant;
import java.util.UUID;

public record WalletResponse(UUID id, String ownerName, long balanceMinor, String currency, Instant createdAt) {

    public static WalletResponse from(Wallet w) {
        return new WalletResponse(w.getId(), w.getOwnerName(), w.getBalanceMinor(), "INR", w.getCreatedAt());
    }
}
