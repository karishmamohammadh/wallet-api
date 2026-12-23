package com.karishma.wallet.wallet;

import com.karishma.wallet.config.RetryOnConflict;
import com.karishma.wallet.error.InsufficientFundsException;
import com.karishma.wallet.error.InvalidAmountException;
import com.karishma.wallet.error.WalletNotFoundException;
import com.karishma.wallet.ledger.EntryType;
import com.karishma.wallet.ledger.LedgerEntry;
import com.karishma.wallet.ledger.LedgerRepository;
import com.karishma.wallet.outbox.OutboxEvent;
import com.karishma.wallet.outbox.OutboxRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WalletService {

    private final WalletRepository repository;

    private final LedgerRepository ledger;

    private final OutboxRepository outbox;

    public WalletService(WalletRepository repository, LedgerRepository ledger, OutboxRepository outbox) {
        this.repository = repository;
        this.ledger = ledger;
        this.outbox = outbox;
    }

    @Transactional
    public Wallet create(String ownerName) {
        return repository.save(new Wallet(ownerName));
    }

    @Transactional(readOnly = true)
    public Wallet get(UUID id) {
        return repository.findById(id).orElseThrow(() -> new WalletNotFoundException(id));
    }

    @RetryOnConflict
    @Transactional
    public LedgerEntry deposit(UUID walletId, long amountMinor) {
        requirePositive(amountMinor);
        Wallet wallet = get(walletId);
        credit(wallet, amountMinor);
        outbox.save(new OutboxEvent(walletId, "wallet.deposited", amountMinor));
        return ledger.save(new LedgerEntry(walletId, EntryType.DEPOSIT, amountMinor, null));
    }

    @RetryOnConflict
    @Transactional
    public LedgerEntry withdraw(UUID walletId, long amountMinor, String category) {
        requirePositive(amountMinor);
        Wallet wallet = get(walletId);
        debit(wallet, amountMinor);
        outbox.save(new OutboxEvent(walletId, "wallet.withdrawn", amountMinor));
        return ledger.save(new LedgerEntry(walletId, EntryType.WITHDRAWAL, amountMinor, category));
    }

    public static void credit(Wallet wallet, long amountMinor) {
        try {
            wallet.setBalanceMinor(Math.addExact(wallet.getBalanceMinor(), amountMinor));
        } catch (ArithmeticException e) {
            throw new InvalidAmountException("Balance would overflow");
        }
    }

    public static void debit(Wallet wallet, long amountMinor) {
        if (wallet.getBalanceMinor() < amountMinor) {
            throw new InsufficientFundsException(wallet.getBalanceMinor(), amountMinor);
        }
        wallet.setBalanceMinor(wallet.getBalanceMinor() - amountMinor);
    }

    public static void requirePositive(long amountMinor) {
        if (amountMinor < 1) {
            throw new InvalidAmountException("amountMinor must be at least 1");
        }
    }
}
