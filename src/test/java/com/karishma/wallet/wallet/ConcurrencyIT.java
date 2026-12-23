package com.karishma.wallet.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import com.karishma.wallet.support.IntegrationTestBase;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class ConcurrencyIT extends IntegrationTestBase {

    private static final int TIMEOUT_SECONDS = 10;

    private String newWallet(long deposit) {
        String id = (String) rest.postForEntity("/wallets", Map.of("ownerName", "Asha"), Map.class).getBody().get("id");
        if (deposit > 0) {
            assertThat(post("/wallets/" + id + "/deposit", Map.of("amountMinor", deposit))).isEqualTo(200);
        }
        return id;
    }

    private int post(String url, Map<String, Object> body) {
        return postWithKey(url, body, Map.class).getStatusCode().value();
    }

    private Callable<Integer> transfer(String from, String to) {
        return () -> post("/transfers", Map.of("fromWalletId", from, "toWalletId", to, "amountMinor", 10));
    }

    private long balance(String id) {
        return jdbc.queryForObject("select balance_minor from wallets where id = ?::uuid", Long.class, id);
    }

    private int ledgerRows(String id, String type) {
        return jdbc.queryForObject("select count(*) from ledger_entries where wallet_id = ?::uuid and type = ?",
                Integer.class, id, type);
    }

    /** Releases all requests together and returns their HTTP statuses; a request over the timeout fails the test. */
    private List<Integer> runTogether(List<Callable<Integer>> requests) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(requests.size());
        CountDownLatch gate = new CountDownLatch(requests.size());
        try {
            List<Callable<Integer>> gated = new ArrayList<>();
            for (Callable<Integer> request : requests) {
                gated.add(() -> {
                    gate.countDown();
                    gate.await();
                    return request.call();
                });
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : pool.invokeAll(gated, TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                assertThat(f.isCancelled()).as("request exceeded %d s", TIMEOUT_SECONDS).isFalse();
                statuses.add(f.get());
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void fiftyParallelWithdrawalsNeverOverdraw() throws Exception {
        String id = newWallet(1000);
        List<Integer> statuses = runTogether(Collections.nCopies(50,
                () -> post("/wallets/" + id + "/withdraw", Map.of("amountMinor", 100, "category", "food"))));
        assertThat(Collections.frequency(statuses, 200)).as("statuses %s", statuses).isEqualTo(10);
        assertThat(Collections.frequency(statuses, 422)).as("statuses %s", statuses).isEqualTo(40);
        assertThat(balance(id)).isZero();
        assertThat(ledgerRows(id, "WITHDRAWAL")).isEqualTo(10);
    }

    @Test
    void oppositeTransfersAtSameTimeAllFinishAndTotalIsConserved() throws Exception {
        String a = newWallet(1000);
        String b = newWallet(1000);
        List<Callable<Integer>> requests = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            requests.add(transfer(a, b));
            requests.add(transfer(b, a));
        }
        assertThat(runTogether(requests)).containsOnly(200);
        assertThat(balance(a) + balance(b)).isEqualTo(2000);
        for (String id : List.of(a, b)) {
            assertThat(balance(id)).isEqualTo(1000);
            assertThat(ledgerRows(id, "TRANSFER_OUT")).isEqualTo(25);
            assertThat(ledgerRows(id, "TRANSFER_IN")).isEqualTo(25);
        }
    }

    @Test
    void lostUpdateNeverHappens() throws Exception {
        String id = newWallet(0);
        List<Integer> statuses = runTogether(Collections.nCopies(100,
                () -> post("/wallets/" + id + "/deposit", Map.of("amountMinor", 10))));
        assertThat(statuses).containsOnly(200);
        assertThat(balance(id)).isEqualTo(1000);
        assertThat(ledgerRows(id, "DEPOSIT")).isEqualTo(100);
    }
}
