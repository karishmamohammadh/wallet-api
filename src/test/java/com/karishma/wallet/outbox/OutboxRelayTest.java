package com.karishma.wallet.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;

class OutboxRelayTest {

    private final OutboxRepository outbox = mock(OutboxRepository.class);

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);

    private final OutboxRelay relay = new OutboxRelay(outbox, kafka, new ObjectMapper());

    @Test
    void relayLeavesRowUnpublishedWhenSendFails() {
        OutboxEvent first = new OutboxEvent(UUID.randomUUID(), "wallet.deposited", 1);
        OutboxEvent second = new OutboxEvent(UUID.randomUUID(), "wallet.deposited", 2);
        OutboxEvent third = new OutboxEvent(UUID.randomUUID(), "wallet.deposited", 3);
        when(outbox.findTop100ByPublishedAtIsNullOrderByCreatedAtAsc()).thenReturn(List.of(first, second, third));
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        when(kafka.send(anyString(), eq(second.getAggregateId().toString()), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));

        assertThat(relay.publishPending()).isEqualTo(1);

        assertThat(first.getPublishedAt()).isNotNull();
        verify(outbox).save(first);
        assertThat(second.getPublishedAt()).isNull();
        verify(outbox, never()).save(second);
        // the batch stops at the failure, so later events cannot overtake the failed one
        assertThat(third.getPublishedAt()).isNull();
        verify(kafka, times(2)).send(any(), any(), any());
    }
}
