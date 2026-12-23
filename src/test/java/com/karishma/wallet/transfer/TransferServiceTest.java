package com.karishma.wallet.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.karishma.wallet.error.InsufficientFundsException;
import com.karishma.wallet.error.InvalidAmountException;
import com.karishma.wallet.error.SameWalletTransferException;
import com.karishma.wallet.error.WalletNotFoundException;
import com.karishma.wallet.ledger.LedgerEntry;
import com.karishma.wallet.ledger.LedgerRepository;
import com.karishma.wallet.outbox.OutboxRepository;
import com.karishma.wallet.wallet.Wallet;
import com.karishma.wallet.wallet.WalletRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class TransferServiceTest {

    private final WalletRepository wallets = mock(WalletRepository.class);
    private final LedgerRepository ledger = mock(LedgerRepository.class);
    private final OutboxRepository outbox = mock(OutboxRepository.class);
    private final TransferService service = new TransferService(wallets, ledger, outbox);

    private Wallet wallet(long balance) {
        Wallet w = new Wallet("x");
        ReflectionTestUtils.setField(w, "balanceMinor", balance);
        when(wallets.findById(w.getId())).thenReturn(Optional.of(w));
        return w;
    }

    @Test
    void movesMoneyAndSavesTwoLinkedLedgerRows() {
        Wallet a = wallet(1000);
        Wallet b = wallet(0);
        TransferResult r = service.transfer(a.getId(), b.getId(), 300);
        assertThat(r.fromBalanceMinor()).isEqualTo(700);
        assertThat(r.toBalanceMinor()).isEqualTo(300);
        verify(ledger, org.mockito.Mockito.times(2)).save(any(LedgerEntry.class));
    }

    @Test
    void sameWalletRejectedBeforeLoading() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> service.transfer(id, id, 5)).isInstanceOf(SameWalletTransferException.class);
        verifyNoInteractions(wallets);
    }

    @Test
    void invalidAmountRejectedBeforeLoading() {
        assertThatThrownBy(() -> service.transfer(UUID.randomUUID(), UUID.randomUUID(), 0))
                .isInstanceOf(InvalidAmountException.class);
        verifyNoInteractions(wallets);
    }

    @Test
    void insufficientFundsLeavesBalancesAndLedgerUntouched() {
        Wallet a = wallet(100);
        Wallet b = wallet(0);
        assertThatThrownBy(() -> service.transfer(a.getId(), b.getId(), 101))
                .isInstanceOf(InsufficientFundsException.class);
        assertThat(a.getBalanceMinor()).isEqualTo(100);
        verify(ledger, never()).save(any(LedgerEntry.class));
    }

    @Test
    void missingReceiverThrowsNotFoundBeforeDebit() {
        Wallet a = wallet(100);
        UUID missing = UUID.randomUUID();
        when(wallets.findById(missing)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.transfer(a.getId(), missing, 10)).isInstanceOf(WalletNotFoundException.class);
        assertThat(a.getBalanceMinor()).isEqualTo(100);
    }

    @Test
    void creditOverflowThrowsInvalidAmountAndLeavesSenderUntouched() {
        Wallet a = wallet(100);
        Wallet b = wallet(Long.MAX_VALUE - 1);
        assertThatThrownBy(() -> service.transfer(a.getId(), b.getId(), 5)).isInstanceOf(InvalidAmountException.class)
                .hasMessage("Balance would overflow");
        assertThat(a.getBalanceMinor()).isEqualTo(100);
    }
}
