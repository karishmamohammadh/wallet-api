package com.karishma.wallet.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.karishma.wallet.support.IntegrationTestBase;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

class RetryExhaustedIT extends IntegrationTestBase {

    @MockBean private WalletRepository wallets;

    @ParameterizedTest
    @ValueSource(strings = {"/wallets/%s/deposit", "/wallets/%s/withdraw", "/transfers"})
    void conflictOnEveryAttemptReturns409AfterEightAttempts(String path) {
        UUID id = UUID.randomUUID();
        when(wallets.findById(any())).thenThrow(new ObjectOptimisticLockingFailureException(Wallet.class, id));
        var res = postWithKey(path.formatted(id),
                Map.of("fromWalletId", id, "toWalletId", UUID.randomUUID(), "amountMinor", 10), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(res.getBody()).containsEntry("code", "CONCURRENT_UPDATE");
        verify(wallets, times(8)).findById(any());
    }
}
