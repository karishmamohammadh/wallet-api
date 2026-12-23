package com.karishma.wallet.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.karishma.wallet.support.IntegrationTestBase;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

class OutboxIT extends IntegrationTestBase {

    @Autowired private OutboxRelay relay;
    @Autowired private ObjectMapper json;

    @BeforeAll
    void createTopic() throws Exception {
        try (Admin admin = Admin.create(Map.<String, Object>of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            if (!admin.listTopics().names().get().contains("wallet-events")) {
                admin.createTopics(List.of(new NewTopic("wallet-events", 1, (short) 1))).all().get();
            }
        }
    }

    // other test classes share this database and leave unpublished rows behind
    @BeforeEach
    void clearOutbox() {
        jdbc.update("delete from outbox_events");
    }

    private String newWallet() {
        return (String) rest.postForEntity("/wallets", Map.of("ownerName", "Asha"), Map.class).getBody().get("id");
    }

    private void deposit(String id, long amountMinor) {
        var res = postWithKey("/wallets/" + id + "/deposit", Map.of("amountMinor", amountMinor), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private int rows(String walletId, String condition) {
        return jdbc.queryForObject("select count(*) from outbox_events where aggregate_id = ?::uuid and " + condition,
                Integer.class, walletId);
    }

    /** Reads the topic from the start until it has {@code expected} records for this wallet, or 20 s pass. */
    private List<JsonNode> consume(String walletId, int expected) throws Exception {
        List<JsonNode> found = new ArrayList<>();
        try (var consumer = new KafkaConsumer<>(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()),
                new StringDeserializer(), new StringDeserializer())) {
            var partitions = List.of(new TopicPartition("wallet-events", 0));
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (found.size() < expected && System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> r : consumer.poll(Duration.ofMillis(200))) {
                    if (walletId.equals(r.key())) {
                        found.add(json.readTree(r.value()));
                    }
                }
            }
        }
        return found;
    }

    @Test
    void depositWritesOutboxRowInSameTransaction() throws Exception {
        String id = newWallet();
        deposit(id, 500);

        Map<String, Object> row = jdbc.queryForMap(
                "select id, type, payload::text as payload, published_at, xmin::text as tx from outbox_events"
                        + " where aggregate_id = ?::uuid", id);
        // xmin is the id of the transaction that inserted the row
        assertThat(row.get("tx")).isEqualTo(jdbc.queryForObject(
                "select xmin::text from ledger_entries where wallet_id = ?::uuid", String.class, id));
        assertThat(row).containsEntry("type", "wallet.deposited").containsEntry("published_at", null);
        JsonNode payload = json.readTree((String) row.get("payload"));
        assertThat(payload.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("eventId", "type", "walletId", "amountMinor", "occurredAt");
        assertThat(payload.get("eventId").asText()).isEqualTo(row.get("id").toString());
        assertThat(payload.get("walletId").asText()).isEqualTo(id);
        assertThat(payload.get("amountMinor").asLong()).isEqualTo(500);
    }

    @Test
    void failedWithdrawWritesNoOutboxRow() {
        String id = newWallet();
        var res = postWithKey("/wallets/" + id + "/withdraw", Map.of("amountMinor", 500, "category", "food"), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(rows(id, "true")).isZero();
    }

    @Test
    void relayPublishesToKafkaAndMarksPublished() throws Exception {
        String id = newWallet();
        deposit(id, 500);

        assertThat(relay.publishPending()).isEqualTo(1);

        assertThat(rows(id, "published_at is not null")).isEqualTo(1);
        assertThat(relay.publishPending()).isZero();
        assertThat(consume(id, 1)).singleElement()
                .satisfies(e -> assertThat(e.get("type").asText()).isEqualTo("wallet.deposited"));
    }

    @Test
    void eventsForOneWalletArriveInOrder() throws Exception {
        String id = newWallet();
        String other = newWallet();
        for (int amount = 1; amount <= 20; amount++) {
            deposit(id, amount);
        }
        postWithKey("/wallets/" + id + "/withdraw", Map.of("amountMinor", 21, "category", "food"), Map.class);
        postWithKey("/transfers", Map.of("fromWalletId", id, "toWalletId", other, "amountMinor", 22), Map.class);

        assertThat(relay.publishPending()).isEqualTo(22);

        List<JsonNode> events = consume(id, 22);
        assertThat(events).extracting(e -> e.get("amountMinor").asInt())
                .containsExactlyElementsOf(IntStream.rangeClosed(1, 22).boxed().toList());
        assertThat(events.get(20).get("type").asText()).isEqualTo("wallet.withdrawn");
        JsonNode transfer = events.get(21);
        assertThat(transfer.get("type").asText()).isEqualTo("wallet.transferred");
        assertThat(transfer.get("walletId").asText()).isEqualTo(id);
        assertThat(transfer.get("fromWalletId").asText()).isEqualTo(id);
        assertThat(transfer.get("toWalletId").asText()).isEqualTo(other);
    }

    @Test
    void kafkaDownDoesNotFailTheApiCall() throws Exception {
        String id = newWallet();
        // pause, not stop: a restarted container gets a new host port, which breaks every cached test context
        var docker = KAFKA.getDockerClient();
        docker.pauseContainerCmd(KAFKA.getContainerId()).exec();
        try {
            long start = System.nanoTime();
            deposit(id, 500);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
            assertThat(relay.publishPending()).isZero();
            assertThat(rows(id, "published_at is null")).isEqualTo(1);
        } finally {
            docker.unpauseContainerCmd(KAFKA.getContainerId()).exec();
        }

        await().atMost(Duration.ofSeconds(60)).until(() -> relay.publishPending() == 1);
        assertThat(rows(id, "published_at is not null")).isEqualTo(1);
        // delivery is at least once: the send that timed out may also have reached the broker
        String eventId = jdbc.queryForObject("select id::text from outbox_events where aggregate_id = ?::uuid",
                String.class, id);
        assertThat(consume(id, 1)).isNotEmpty()
                .allSatisfy(e -> assertThat(e.get("eventId").asText()).isEqualTo(eventId));
    }
}
