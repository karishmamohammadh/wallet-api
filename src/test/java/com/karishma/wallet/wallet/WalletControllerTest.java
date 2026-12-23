package com.karishma.wallet.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import com.karishma.wallet.support.IntegrationTestBase;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class WalletControllerTest extends IntegrationTestBase {

    @SuppressWarnings("unchecked")
    private ResponseEntity<Map<String, Object>> post(Map<String, String> body) {
        return (ResponseEntity<Map<String, Object>>) (ResponseEntity<?>) rest.postForEntity("/wallets", body, Map.class);
    }

    @Test
    void createWalletReturns201WithZeroBalance() {
        var res = post(Map.of("ownerName", "Asha"));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(res.getBody()).containsEntry("ownerName", "Asha").containsEntry("currency", "INR");
        assertThat(((Number) res.getBody().get("balanceMinor")).longValue()).isZero();

        var fetched = rest.getForEntity("/wallets/" + res.getBody().get("id"), Map.class);
        assertThat(fetched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(fetched.getBody()).containsEntry("ownerName", "Asha");
    }

    @Test
    void getUnknownWalletReturns404WithCode() {
        var res = rest.getForEntity("/wallets/" + UUID.randomUUID(), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(res.getBody()).containsEntry("code", "WALLET_NOT_FOUND");
    }

    @Test
    void blankOwnerNameReturns400WithCode() {
        var res = post(Map.of("ownerName", " "));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody()).containsEntry("code", "VALIDATION_FAILED");
    }
}
