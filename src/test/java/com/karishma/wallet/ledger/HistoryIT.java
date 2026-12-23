package com.karishma.wallet.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.karishma.wallet.support.IntegrationTestBase;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

class HistoryIT extends IntegrationTestBase {

    private String walletWithDeposits(int count) {
        String id = (String) rest.postForEntity("/wallets", Map.of("ownerName", "Asha"), Map.class).getBody().get("id");
        for (int i = 1; i <= count; i++) {
            postWithKey("/wallets/" + id + "/deposit", Map.of("amountMinor", i), Map.class);
        }
        return id;
    }

    @Test
    void historyReturnsNewestFirstAndPaginates() {
        String id = walletWithDeposits(25);
        var res = rest.getForEntity("/wallets/" + id + "/transactions?page=0&size=10", Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<?, ?> body = res.getBody();
        List<?> items = (List<?>) body.get("items");
        assertThat(items).hasSize(10);
        assertThat(((Number) body.get("totalItems")).longValue()).isEqualTo(25);
        assertThat(((Number) ((Map<?, ?>) items.get(0)).get("amountMinor")).longValue()).isEqualTo(25);
        assertThat(((Number) ((Map<?, ?>) items.get(9)).get("amountMinor")).longValue()).isEqualTo(16);
    }

    @Test
    void sizeAbove100IsClampedTo100() {
        String id = walletWithDeposits(1);
        var res = rest.getForEntity("/wallets/" + id + "/transactions?size=500", Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) res.getBody().get("size")).intValue()).isEqualTo(100);
        assertThat((List<?>) res.getBody().get("items")).hasSizeLessThanOrEqualTo(100);
    }

    @Test
    void historyOfUnknownWalletReturns404() {
        var res = rest.getForEntity("/wallets/" + UUID.randomUUID() + "/transactions", Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(res.getBody()).containsEntry("code", "WALLET_NOT_FOUND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=2147483647", "page=2147483647&size=100", "page=-1", "size=0"})
    void outOfRangePagingIsClamped(String query) {
        String id = walletWithDeposits(1);
        var res = rest.getForEntity("/wallets/" + id + "/transactions?" + query, Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
    }
}
