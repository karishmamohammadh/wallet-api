package com.karishma.wallet.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Delivers at least once: a crash or timeout around the acknowledgement resends, so consumers dedupe on eventId. */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private static final String TOPIC = "wallet-events";

    // Longer than the producer's delivery.timeout.ms, so a send has really ended before we retry it.
    private static final long SEND_TIMEOUT_SECONDS = 7;

    // 15 s + max.block.ms (5 s) + SEND_TIMEOUT = 27 s stays under lockAtMostFor (30 s), so no other instance overlaps
    // this batch. Database time is not included; about 3 s is left for it.
    private static final Duration BATCH_LIMIT = Duration.ofSeconds(15);

    private final OutboxRepository outbox;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;

    public OutboxRelay(OutboxRepository outbox, KafkaTemplate<String, String> kafka, ObjectMapper json) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.json = json;
    }

    // Not @Transactional: waiting for Kafka must not hold a database connection.
    @Scheduled(fixedDelay = 1000)
    @SchedulerLock(name = "outboxRelay", lockAtMostFor = "30s")
    public int publishPending() {
        long start = System.nanoTime();
        int published = 0;
        for (OutboxEvent event : outbox.findTop100ByPublishedAtIsNullOrderByCreatedAtAsc()) {
            // Stop at the first failure: sending later events would break the order within a wallet.
            if (System.nanoTime() - start > BATCH_LIMIT.toNanos() || !send(event)) {
                break;
            }
            event.markPublished();
            outbox.save(event);
            published++;
        }
        return published;
    }

    private boolean send(OutboxEvent event) {
        try {
            kafka.send(TOPIC, event.getAggregateId().toString(), json.writeValueAsString(event.getPayload()))
                    .get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | TimeoutException | KafkaException | JsonProcessingException e) {
            log.warn("Outbox event {} not published, will retry: {}", event.getId(), e.toString());
            return false;
        }
    }
}
