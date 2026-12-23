package com.karishma.wallet.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ledger_entries")
public class LedgerEntry {

    @Id
    private UUID id;

    @Column(name = "wallet_id", nullable = false)
    private UUID walletId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EntryType type;

    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;

    private String category;

    @Column(name = "counterparty_wallet_id")
    private UUID counterpartyWalletId;

    @Column(name = "transfer_id")
    private UUID transferId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected LedgerEntry() {}

    public LedgerEntry(UUID walletId, EntryType type, long amountMinor, String category) {
        this.id = UUID.randomUUID();
        this.walletId = walletId;
        this.type = type;
        this.amountMinor = amountMinor;
        this.category = category;
        this.createdAt = Instant.now();
    }

    public LedgerEntry(UUID walletId, EntryType type, long amountMinor, UUID counterpartyWalletId, UUID transferId) {
        this(walletId, type, amountMinor, (String) null);
        this.counterpartyWalletId = counterpartyWalletId;
        this.transferId = transferId;
    }

    public UUID getId() { return id; }
    public UUID getWalletId() { return walletId; }
    public EntryType getType() { return type; }
    public long getAmountMinor() { return amountMinor; }
    public String getCategory() { return category; }
    public UUID getCounterpartyWalletId() { return counterpartyWalletId; }
    public UUID getTransferId() { return transferId; }
    public Instant getCreatedAt() { return createdAt; }
}
