package com.karishma.wallet.wallet;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "wallets")
public class Wallet {

    @Id
    private UUID id;

    @Column(name = "owner_name", nullable = false)
    private String ownerName;

    @Column(name = "balance_minor", nullable = false)
    private long balanceMinor;

    @Version
    private long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Wallet() {}

    public Wallet(String ownerName) {
        this.id = UUID.randomUUID();
        this.ownerName = ownerName;
        this.createdAt = Instant.now();
    }

    void setBalanceMinor(long balanceMinor) { this.balanceMinor = balanceMinor; }

    public UUID getId() { return id; }
    public String getOwnerName() { return ownerName; }
    public long getBalanceMinor() { return balanceMinor; }
    public long getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
}
