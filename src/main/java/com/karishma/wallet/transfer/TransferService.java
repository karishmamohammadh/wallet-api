package com.karishma.wallet.transfer;

import com.karishma.wallet.config.RetryOnConflict;
import com.karishma.wallet.error.SameWalletTransferException;
import com.karishma.wallet.error.WalletNotFoundException;
import com.karishma.wallet.ledger.EntryType;
import com.karishma.wallet.ledger.LedgerEntry;
import com.karishma.wallet.ledger.LedgerRepository;
import com.karishma.wallet.outbox.OutboxEvent;
import com.karishma.wallet.outbox.OutboxRepository;
import com.karishma.wallet.wallet.Wallet;
import com.karishma.wallet.wallet.WalletRepository;
import com.karishma.wallet.wallet.WalletService;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TransferService {

    private final WalletRepository wallets;

    private final LedgerRepository ledger;

    private final OutboxRepository outbox;

    public TransferService(WalletRepository wallets, LedgerRepository ledger, OutboxRepository outbox) {
        this.wallets = wallets;
        this.ledger = ledger;
        this.outbox = outbox;
    }

    @RetryOnConflict
    @Transactional
    public TransferResult transfer(UUID fromId, UUID toId, long amountMinor) {
        WalletService.requirePositive(amountMinor);
        if (fromId.equals(toId)) {
            throw new SameWalletTransferException();
        }
        Wallet from = wallets.findById(fromId).orElseThrow(() -> new WalletNotFoundException(fromId));
        Wallet to = wallets.findById(toId).orElseThrow(() -> new WalletNotFoundException(toId));
        // the order of these calls does not matter: hibernate.order_updates in application.yml sorts the updates by id
        WalletService.credit(to, amountMinor);
        WalletService.debit(from, amountMinor);
        UUID transferId = UUID.randomUUID();
        ledger.save(new LedgerEntry(fromId, EntryType.TRANSFER_OUT, amountMinor, toId, transferId));
        ledger.save(new LedgerEntry(toId, EntryType.TRANSFER_IN, amountMinor, fromId, transferId));
        outbox.save(new OutboxEvent(fromId, toId, amountMinor));
        return new TransferResult(transferId, from.getBalanceMinor(), to.getBalanceMinor());
    }
}
