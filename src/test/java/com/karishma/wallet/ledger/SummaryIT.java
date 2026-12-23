package com.karishma.wallet.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.karishma.wallet.support.IntegrationTestBase;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class SummaryIT extends IntegrationTestBase {

    private String wallet() {
        String id = (String) rest.postForEntity("/wallets", Map.of("ownerName", "Asha"), Map.class).getBody().get("id");
        postWithKey("/wallets/" + id + "/deposit", Map.of("amountMinor", 100000), Map.class);
        return id;
    }

    private void withdraw(String id, long amount, String category) {
        Map<String, Object> body = category == null
                ? Map.of("amountMinor", amount) : Map.of("amountMinor", amount, "category", category);
        postWithKey("/wallets/" + id + "/withdraw", body, Map.class);
    }

    private void insert(String walletId, String type, long amount, String category, String at) {
        jdbc.update("insert into ledger_entries (id, wallet_id, type, amount_minor, category, created_at) values (?,?,?,?,?,?)",
                UUID.randomUUID(), UUID.fromString(walletId), type, amount, category, Timestamp.from(Instant.parse(at)));
    }

    private Map<?, ?> summary(String id, String month) {
        var res = rest.getForEntity("/wallets/" + id + "/summary?month=" + month, Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        return res.getBody();
    }

    private String thisMonth() {
        return java.time.YearMonth.now(java.time.ZoneOffset.UTC).toString();
    }

    private long num(Object o) {
        return ((Number) o).longValue();
    }

    @Test
    void summaryGroupsWithdrawalsByCategory() {
        String id = wallet();
        withdraw(id, 300, "food");
        withdraw(id, 200, "food");
        withdraw(id, 100, "travel");
        Map<?, ?> body = summary(id, thisMonth());
        assertThat(num(body.get("totalMinor"))).isEqualTo(600);
        List<?> cats = (List<?>) body.get("categories");
        assertThat(cats).hasSize(2);
        assertThat(((Map<?, ?>) cats.get(0)).get("category")).isEqualTo("food");
        assertThat(num(((Map<?, ?>) cats.get(0)).get("totalMinor"))).isEqualTo(500);
        assertThat(((Map<?, ?>) cats.get(1)).get("category")).isEqualTo("travel");
    }

    @Test
    void summaryIgnoresDepositsAndTransfers() {
        String id = wallet();
        String other = wallet();
        withdraw(id, 100, "food");
        postWithKey("/transfers", Map.of("fromWalletId", id, "toWalletId", other, "amountMinor", 400), Map.class);
        Map<?, ?> body = summary(id, thisMonth());
        assertThat(num(body.get("totalMinor"))).isEqualTo(100);
        assertThat((List<?>) body.get("categories")).hasSize(1);
    }

    @Test
    void summaryExcludesOtherMonths() {
        String id = wallet();
        insert(id, "WITHDRAWAL", 70, "food", "2026-11-30T23:59:59Z");
        insert(id, "WITHDRAWAL", 30, "food", "2026-12-01T00:00:00Z");
        assertThat(num(summary(id, "2026-12").get("totalMinor"))).isEqualTo(30);
        assertThat(num(summary(id, "2026-11").get("totalMinor"))).isEqualTo(70);
    }

    @Test
    void nullCategoryIsGroupedAsUncategorized() {
        String id = wallet();
        withdraw(id, 50, null);
        List<?> cats = (List<?>) summary(id, thisMonth()).get("categories");
        assertThat(((Map<?, ?>) cats.get(0)).get("category")).isEqualTo("uncategorized");
    }

    @Test
    void invalidMonthReturns400() {
        String id = wallet();
        for (String q : List.of("?month=2026-13", "?month=abc", "?month=%2B999999999-12", "")) {
            // a URI, because a String would have its % encoded again
            var res = rest.getForEntity(URI.create(rest.getRootUri() + "/wallets/" + id + "/summary" + q), Map.class);
            assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(res.getBody()).containsEntry("code", "VALIDATION_FAILED");
        }
    }

    @Test
    void emptyMonthReturnsZeroAndEmptyList() {
        Map<?, ?> body = summary(wallet(), "2020-01");
        assertThat(num(body.get("totalMinor"))).isZero();
        assertThat((List<?>) body.get("categories")).isEmpty();
    }

    @Test
    void unknownWalletReturns404() {
        var res = rest.getForEntity("/wallets/" + UUID.randomUUID() + "/summary?month=2026-12", Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(res.getBody()).containsEntry("code", "WALLET_NOT_FOUND");
    }
}
