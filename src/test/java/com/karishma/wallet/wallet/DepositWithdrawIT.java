package com.karishma.wallet.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import com.karishma.wallet.support.IntegrationTestBase;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

class DepositWithdrawIT extends IntegrationTestBase {

    private String newWallet() {
        return (String) rest.postForEntity("/wallets", Map.of("ownerName", "Asha"), Map.class).getBody().get("id");
    }

    private long balance(String id) {
        return ((Number) rest.getForEntity("/wallets/" + id, Map.class).getBody().get("balanceMinor")).longValue();
    }

    private int ledgerRows(String id) {
        return jdbc.queryForObject("select count(*) from ledger_entries where wallet_id = ?::uuid", Integer.class, id);
    }

    @Test
    void depositThenWithdrawUpdatesBalanceAndLedger() {
        String id = newWallet();
        var dep = postWithKey("/wallets/" + id + "/deposit", Map.of("amountMinor", 1000), Map.class);
        assertThat(dep.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(dep.getBody()).containsEntry("type", "DEPOSIT");
        var wd = postWithKey("/wallets/" + id + "/withdraw", Map.of("amountMinor", 300, "category", "food"), Map.class);
        assertThat(wd.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(wd.getBody()).containsEntry("type", "WITHDRAWAL").containsEntry("category", "food");
        assertThat(balance(id)).isEqualTo(700);
        assertThat(ledgerRows(id)).isEqualTo(2);
    }

    @Test
    void failedWithdrawLeavesBalanceAndLedgerUnchanged() {
        String id = newWallet();
        postWithKey("/wallets/" + id + "/deposit", Map.of("amountMinor", 100), Map.class);
        var res = postWithKey("/wallets/" + id + "/withdraw", Map.of("amountMinor", 500, "category", "food"), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(res.getBody()).containsEntry("code", "INSUFFICIENT_FUNDS");
        assertThat(balance(id)).isEqualTo(100);
        assertThat(ledgerRows(id)).isEqualTo(1);
    }

    @Test
    void zeroAmountReturns400InvalidAmount() {
        String id = newWallet();
        var res = postWithKey("/wallets/" + id + "/deposit", Map.of("amountMinor", 0), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody()).containsEntry("code", "INVALID_AMOUNT");
    }

    @Test
    void negativeAmountReturns400InvalidAmount() {
        String id = newWallet();
        var res = postWithKey("/wallets/" + id + "/deposit", Map.of("amountMinor", -5), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody()).containsEntry("code", "INVALID_AMOUNT");
    }

    @Test
    void depositToUnknownWalletReturns404() {
        var res = postWithKey("/wallets/" + java.util.UUID.randomUUID() + "/deposit", Map.of("amountMinor", 5), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(res.getBody()).containsEntry("code", "WALLET_NOT_FOUND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"deposit", "withdraw"})
    void fractionalAmountReturns400AndMovesNothing(String operation) {
        String id = newWallet();
        postWithKey("/wallets/" + id + "/deposit", Map.of("amountMinor", 100), Map.class);
        var res = postWithKey("/wallets/" + id + "/" + operation, Map.of("amountMinor", 10.9), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody()).containsEntry("code", "VALIDATION_FAILED");
        assertThat(balance(id)).isEqualTo(100);
        assertThat(ledgerRows(id)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"deposit", "withdraw"})
    void unsupportedAcceptReturns406AndMovesNothing(String operation) {
        String id = newWallet();
        postWithKey("/wallets/" + id + "/deposit", Map.of("amountMinor", 100), Map.class);
        var res = postAcceptingPlainText("/wallets/" + id + "/" + operation, Map.of("amountMinor", 10));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.NOT_ACCEPTABLE);
        assertThat(balance(id)).isEqualTo(100);
        assertThat(ledgerRows(id)).isEqualTo(1);
    }
}
