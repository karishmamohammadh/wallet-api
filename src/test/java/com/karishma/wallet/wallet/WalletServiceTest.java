package com.karishma.wallet.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.karishma.wallet.error.InsufficientFundsException;
import com.karishma.wallet.error.InvalidAmountException;
import com.karishma.wallet.ledger.LedgerEntry;
import com.karishma.wallet.ledger.LedgerRepository;
import com.karishma.wallet.outbox.OutboxRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class WalletServiceTest {

    private final WalletRepository wallets = mock(WalletRepository.class);
    private final LedgerRepository ledger = mock(LedgerRepository.class);
    private final OutboxRepository outbox = mock(OutboxRepository.class);
    private final WalletService service = new WalletService(wallets, ledger, outbox);

    private Wallet walletWithBalance(long balance) {
        Wallet w = new Wallet("Asha");
        ReflectionTestUtils.setField(w, "balanceMinor", balance);
        when(wallets.findById(w.getId())).thenReturn(Optional.of(w));
        return w;
    }

    @Test
    void withdrawMoreThanBalanceThrowsInsufficientFunds() {
        Wallet w = walletWithBalance(100);
        assertThatThrownBy(() -> service.withdraw(w.getId(), 101, "food"))
                .isInstanceOf(InsufficientFundsException.class);
        assertThat(w.getBalanceMinor()).isEqualTo(100);
        verify(ledger, never()).save(any(LedgerEntry.class));
    }

    @Test
    void depositZeroThrowsInvalidAmount() {
        Wallet w = walletWithBalance(0);
        assertThatThrownBy(() -> service.deposit(w.getId(), 0)).isInstanceOf(InvalidAmountException.class);
    }

    @Test
    void depositNegativeThrowsInvalidAmount() {
        Wallet w = walletWithBalance(0);
        assertThatThrownBy(() -> service.deposit(w.getId(), -5)).isInstanceOf(InvalidAmountException.class);
    }

    @Test
    void depositThatOverflowsLongThrowsInvalidAmount() {
        Wallet w = walletWithBalance(Long.MAX_VALUE - 1);
        assertThatThrownBy(() -> service.deposit(w.getId(), 5)).isInstanceOf(InvalidAmountException.class)
                .hasMessage("Balance would overflow");
        assertThat(w.getBalanceMinor()).isEqualTo(Long.MAX_VALUE - 1);
    }
}
