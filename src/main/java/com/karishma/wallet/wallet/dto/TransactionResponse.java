package com.karishma.wallet.wallet.dto;

import com.karishma.wallet.ledger.EntryType;
import com.karishma.wallet.ledger.LedgerEntry;
import java.time.Instant;
import java.util.UUID;

public record TransactionResponse(UUID id, UUID walletId, EntryType type, long amountMinor,
        String category, UUID counterpartyWalletId, Instant createdAt) {

    public static TransactionResponse from(LedgerEntry e) {
        return new TransactionResponse(e.getId(), e.getWalletId(), e.getType(), e.getAmountMinor(),
                e.getCategory(), e.getCounterpartyWalletId(), e.getCreatedAt());
    }
}
