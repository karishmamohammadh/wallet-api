package com.karishma.wallet.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.karishma.wallet.support.IntegrationTestBase;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/** The real schedule and lock. The context is closed afterwards so its relay cannot disturb other tests. */
@DirtiesContext
@TestPropertySource(properties = "outbox.scheduling.enabled=true")
class OutboxSchedulingIT extends IntegrationTestBase {

    @Autowired private OutboxRepository outbox;

    @Test
    void scheduledRelayPublishesOnlyWhileItCanTakeTheLock() {
        await().atMost(Duration.ofSeconds(30)).until(() ->
                jdbc.queryForObject("select count(*) from shedlock where name = 'outboxRelay'", Integer.class) == 1);
        // another instance takes the lock; retry until our own relay is not the holder
        await().atMost(Duration.ofSeconds(30)).until(() -> jdbc.update(
                "update shedlock set lock_until = timezone('utc', now()) + interval '1 hour', locked_by = 'other'"
                        + " where name = 'outboxRelay' and lock_until <= timezone('utc', now())") == 1);
        OutboxEvent event = outbox.save(new OutboxEvent(UUID.randomUUID(), "wallet.deposited", 1));

        await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(5)).until(() -> !published(event));

        jdbc.update("update shedlock set lock_until = timezone('utc', now()) where name = 'outboxRelay'");
        await().atMost(Duration.ofSeconds(30)).until(() -> published(event));
        assertThat(jdbc.queryForObject("select locked_by from shedlock where name = 'outboxRelay'", String.class))
                .isNotEqualTo("other");
    }

    private boolean published(OutboxEvent event) {
        return outbox.findById(event.getId()).orElseThrow().getPublishedAt() != null;
    }
}
