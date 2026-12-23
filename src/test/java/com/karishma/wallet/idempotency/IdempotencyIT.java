package com.karishma.wallet.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import com.karishma.wallet.support.IntegrationTestBase;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

class IdempotencyIT extends IntegrationTestBase {

    private String newWallet(long deposit) {
        String id = (String) rest.postForEntity("/wallets", Map.of("ownerName", "Asha"), Map.class).getBody().get("id");
        if (deposit > 0) {
            deposit(id, deposit);
        }
        return id;
    }

    private void deposit(String id, long amount) {
        var res = postWithKey("/wallets/" + id + "/deposit", Map.of("amountMinor", amount), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private Map<String, Object> transfer(String from, String to, long amount) {
        return Map.of("fromWalletId", from, "toWalletId", to, "amountMinor", amount);
    }

    private void assertMoved(String from, String to, long fromBalance, long toBalance, int transfers) {
        assertThat(balance(from)).isEqualTo(fromBalance);
        assertThat(balance(to)).isEqualTo(toBalance);
        assertThat(ledgerRows(from, "TRANSFER_OUT")).isEqualTo(transfers);
        assertThat(ledgerRows(to, "TRANSFER_IN")).isEqualTo(transfers);
    }

    private long balance(String id) {
        return jdbc.queryForObject("select balance_minor from wallets where id = ?::uuid", Long.class, id);
    }

    private int ledgerRows(String id, String type) {
        return jdbc.queryForObject("select count(*) from ledger_entries where wallet_id = ?::uuid and type = ?",
                Integer.class, id, type);
    }

    @Test
    void retriedTransferWithSameKeyMovesMoneyOnce() {
        String from = newWallet(1000);
        String to = newWallet(0);
        String key = UUID.randomUUID().toString();
        var first = postWithKey(key, "/transfers", transfer(from, to, 300), String.class);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        for (int i = 0; i < 4; i++) {
            var repeat = postWithKey(key, "/transfers", transfer(from, to, 300), String.class);
            assertThat(repeat.getStatusCode()).isEqualTo(first.getStatusCode());
            assertThat(repeat.getBody()).isEqualTo(first.getBody());
            assertThat(repeat.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON)
                    .isEqualTo(first.getHeaders().getContentType());
        }
        assertMoved(from, to, 700, 300, 1);
    }

    @Test
    void sameKeyDifferentAmountReturns422() {
        String from = newWallet(1000);
        String to = newWallet(0);
        String key = UUID.randomUUID().toString();
        postWithKey(key, "/transfers", transfer(from, to, 300), Map.class);
        var res = postWithKey(key, "/transfers", transfer(from, to, 400), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(res.getBody()).containsEntry("code", "IDEMPOTENCY_KEY_REUSED");
        assertMoved(from, to, 700, 300, 1);
    }

    // The percent-encoded path reaches the transfer controller too, so it must not skip the check.
    @ParameterizedTest
    @ValueSource(strings = {"/wallets/%s/deposit", "/wallets/%s/withdraw", "/transfers", "/%%74ransfers"})
    void missingHeaderReturns400(String path) {
        String from = newWallet(1000);
        String to = newWallet(0);
        URI url = URI.create(rest.getRootUri() + path.formatted(from));
        var res = rest.postForEntity(url, transfer(from, to, 10), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody()).containsEntry("code", "MISSING_IDEMPOTENCY_KEY");
        assertMoved(from, to, 1000, 0, 0);
    }

    @Test
    void insufficientFundsIsReplayedEvenAfterBalanceGrows() {
        String from = newWallet(100);
        String to = newWallet(0);
        String key = UUID.randomUUID().toString();
        var first = postWithKey(key, "/transfers", transfer(from, to, 500), String.class);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(first.getBody()).contains("INSUFFICIENT_FUNDS");
        deposit(from, 1000);
        var repeat = postWithKey(key, "/transfers", transfer(from, to, 500), String.class);
        assertThat(repeat.getStatusCode()).isEqualTo(first.getStatusCode());
        assertThat(repeat.getBody()).isEqualTo(first.getBody());
        assertThat(repeat.getHeaders().getContentType()).isEqualTo(first.getHeaders().getContentType());
        assertMoved(from, to, 1100, 0, 0);
    }

    @Test
    void tenParallelRequestsWithSameKeyMoveMoneyOnce() throws Exception {
        String from = newWallet(1000);
        String to = newWallet(0);
        String key = UUID.randomUUID().toString();
        Map<String, Object> body = transfer(from, to, 50);
        CountDownLatch gate = new CountDownLatch(10);
        Callable<ResponseEntity<String>> request = () -> {
            gate.countDown();
            gate.await();
            return postWithKey(key, "/transfers", body, String.class);
        };
        ExecutorService pool = Executors.newFixedThreadPool(10);
        List<String> okBodies = new ArrayList<>();
        try {
            for (Future<ResponseEntity<String>> f : pool.invokeAll(Collections.nCopies(10, request), 30, TimeUnit.SECONDS)) {
                ResponseEntity<String> res = f.get();
                if (res.getStatusCode() == HttpStatus.OK) {
                    okBodies.add(res.getBody());
                } else {
                    assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(res.getBody()).contains("REQUEST_IN_PROGRESS");
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(okBodies).isNotEmpty();
        assertThat(okBodies).containsOnly(okBodies.get(0));
        assertMoved(from, to, 950, 50, 1);
    }

    @Test
    void sameKeyAndBodyOnAnotherWalletReturns422() {
        String first = newWallet(0);
        String second = newWallet(0);
        String key = UUID.randomUUID().toString();
        Map<String, Object> body = Map.of("amountMinor", 100);
        assertThat(postWithKey(key, "/wallets/" + first + "/deposit", body, Map.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        var res = postWithKey(key, "/wallets/" + second + "/deposit", body, Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(res.getBody()).containsEntry("code", "IDEMPOTENCY_KEY_REUSED");
        assertThat(balance(second)).isZero();
        assertThat(ledgerRows(second, "DEPOSIT")).isZero();
    }

    @Test
    void oversizedBodyReturns413WithoutClaimingTheKey() {
        String id = newWallet(0);
        String url = "/wallets/" + id + "/deposit";
        String key = UUID.randomUUID().toString();
        var res = postWithKey(key, url, Map.of("amountMinor", 100, "category", "x".repeat(16 * 1024)), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        assertThat(res.getBody()).containsEntry("code", "PAYLOAD_TOO_LARGE");
        assertThat(balance(id)).isZero();
        assertThat(ledgerRows(id, "DEPOSIT")).isZero();
        assertThat(postWithKey(key, url, Map.of("amountMinor", 100), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(balance(id)).isEqualTo(100);
    }
}
