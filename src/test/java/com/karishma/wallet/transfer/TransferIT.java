package com.karishma.wallet.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import com.karishma.wallet.support.IntegrationTestBase;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

class TransferIT extends IntegrationTestBase {

    private String newWallet(String owner, long deposit) {
        String id = (String) rest.postForEntity("/wallets", Map.of("ownerName", owner), Map.class).getBody().get("id");
        if (deposit > 0) {
            postWithKey("/wallets/" + id + "/deposit", Map.of("amountMinor", deposit), Map.class);
        }
        return id;
    }

    private long balance(String id) {
        return ((Number) rest.getForEntity("/wallets/" + id, Map.class).getBody().get("balanceMinor")).longValue();
    }

    private int transferRows(String walletId) {
        return jdbc.queryForObject(
                "select count(*) from ledger_entries where wallet_id = ?::uuid and transfer_id is not null",
                Integer.class, walletId);
    }

    private Map<String, Object> body(String from, String to, long amount) {
        return Map.of("fromWalletId", from, "toWalletId", to, "amountMinor", amount);
    }

    @Test
    void transferMovesMoneyAndWritesTwoLedgerRows() {
        String asha = newWallet("Asha", 1000);
        String ravi = newWallet("Ravi", 0);
        var res = postWithKey("/transfers", body(asha, ravi, 300), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) res.getBody().get("fromBalanceMinor")).longValue()).isEqualTo(700);
        assertThat(((Number) res.getBody().get("toBalanceMinor")).longValue()).isEqualTo(300);
        assertThat(balance(asha)).isEqualTo(700);
        assertThat(balance(ravi)).isEqualTo(300);
        var out = jdbc.queryForMap("select * from ledger_entries where wallet_id = ?::uuid and type = 'TRANSFER_OUT'", asha);
        var in = jdbc.queryForMap("select * from ledger_entries where wallet_id = ?::uuid and type = 'TRANSFER_IN'", ravi);
        assertThat(out.get("transfer_id")).isEqualTo(in.get("transfer_id")).isNotNull();
        assertThat(out.get("transfer_id").toString()).isEqualTo(res.getBody().get("transferId"));
        assertThat(out.get("counterparty_wallet_id").toString()).isEqualTo(ravi);
        assertThat(in.get("counterparty_wallet_id").toString()).isEqualTo(asha);
    }

    @Test
    void transferMoreThanBalanceReturns422AndMovesNothing() {
        String asha = newWallet("Asha", 100);
        String ravi = newWallet("Ravi", 0);
        var res = postWithKey("/transfers", body(asha, ravi, 500), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(res.getBody()).containsEntry("code", "INSUFFICIENT_FUNDS");
        assertThat(balance(asha)).isEqualTo(100);
        assertThat(balance(ravi)).isZero();
        assertThat(transferRows(asha)).isZero();
        assertThat(transferRows(ravi)).isZero();
    }

    @Test
    void transferToSameWalletReturns400SameWallet() {
        String asha = newWallet("Asha", 100);
        var res = postWithKey("/transfers", body(asha, asha, 10), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody()).containsEntry("code", "SAME_WALLET");
        assertThat(balance(asha)).isEqualTo(100);
        assertThat(transferRows(asha)).isZero();
    }

    @Test
    void transferToUnknownWalletReturns404AndSenderBalanceUnchanged() {
        String asha = newWallet("Asha", 100);
        var res = postWithKey("/transfers", body(asha, UUID.randomUUID().toString(), 10), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(res.getBody()).containsEntry("code", "WALLET_NOT_FOUND");
        assertThat(balance(asha)).isEqualTo(100);
        assertThat(transferRows(asha)).isZero();
    }

    @Test
    void transferFromUnknownWalletReturns404() {
        String ravi = newWallet("Ravi", 50);
        var res = postWithKey("/transfers", body(UUID.randomUUID().toString(), ravi, 10), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(res.getBody()).containsEntry("code", "WALLET_NOT_FOUND");
        assertThat(balance(ravi)).isEqualTo(50);
        assertThat(transferRows(ravi)).isZero();
    }

    @Test
    void zeroAmountReturns400InvalidAmount() {
        String asha = newWallet("Asha", 100);
        String ravi = newWallet("Ravi", 0);
        var res = postWithKey("/transfers", body(asha, ravi, 0), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody()).containsEntry("code", "INVALID_AMOUNT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"fromWalletId", "toWalletId"})
    void missingWalletIdReturns400ValidationFailed(String missing) {
        Map<String, Object> body = new HashMap<>(body(newWallet("Asha", 100), newWallet("Ravi", 0), 10));
        body.remove(missing);
        var res = postWithKey("/transfers", body, Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody()).containsEntry("code", "VALIDATION_FAILED");
    }

    @Test
    void fractionalAmountReturns400AndMovesNothing() {
        String asha = newWallet("Asha", 100);
        String ravi = newWallet("Ravi", 0);
        var res = postWithKey("/transfers",
                Map.of("fromWalletId", asha, "toWalletId", ravi, "amountMinor", 10.9), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody()).containsEntry("code", "VALIDATION_FAILED");
        assertNothingMoved(asha, ravi);
    }

    @Test
    void unsupportedAcceptReturns406AndMovesNothing() {
        String asha = newWallet("Asha", 100);
        String ravi = newWallet("Ravi", 0);
        var res = postAcceptingPlainText("/transfers", body(asha, ravi, 10));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.NOT_ACCEPTABLE);
        assertNothingMoved(asha, ravi);
    }

    private void assertNothingMoved(String asha, String ravi) {
        assertThat(balance(asha)).isEqualTo(100);
        assertThat(balance(ravi)).isZero();
        assertThat(transferRows(asha)).isZero();
        assertThat(transferRows(ravi)).isZero();
    }
}
