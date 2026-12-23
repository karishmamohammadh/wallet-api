package com.karishma.wallet.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "outbox_events")
public class OutboxEvent {

    @Id
    private UUID id;

    @Column(name = "aggregate_id", nullable = false)
    private UUID aggregateId;

    @Column(nullable = false)
    private String type;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private Map<String, Object> payload;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    protected OutboxEvent() {}

    public OutboxEvent(UUID walletId, String type, long amountMinor) {
        this.id = UUID.randomUUID();
        this.aggregateId = walletId;
        this.type = type;
        this.createdAt = Instant.now();
        this.payload = new LinkedHashMap<>();
        payload.put("eventId", id.toString());
        payload.put("type", type);
        payload.put("walletId", walletId.toString());
        payload.put("amountMinor", amountMinor);
        payload.put("occurredAt", createdAt.toString());
    }

    /**
     * A transfer. The aggregate (and so the Kafka key) is the source wallet, whose balance limits the transfer.
     * The event is therefore ordered with the sender's other events, not with the receiver's.
     */
    public OutboxEvent(UUID fromWalletId, UUID toWalletId, long amountMinor) {
        this(fromWalletId, "wallet.transferred", amountMinor);
        payload.put("fromWalletId", fromWalletId.toString());
        payload.put("toWalletId", toWalletId.toString());
    }

    public void markPublished() { this.publishedAt = Instant.now(); }

    public UUID getId() { return id; }
    public UUID getAggregateId() { return aggregateId; }
    public String getType() { return type; }
    public Map<String, Object> getPayload() { return payload; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getPublishedAt() { return publishedAt; }
}
