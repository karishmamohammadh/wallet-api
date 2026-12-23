package com.karishma.wallet.ledger;

import com.karishma.wallet.wallet.WalletService;
import com.karishma.wallet.wallet.dto.PageResponse;
import com.karishma.wallet.wallet.dto.TransactionResponse;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class HistoryService {

    static final int DEFAULT_SIZE = 20;
    static final int MAX_SIZE = 100;

    private final LedgerRepository ledger;
    private final WalletService wallets;

    public HistoryService(LedgerRepository ledger, WalletService wallets) {
        this.ledger = ledger;
        this.wallets = wallets;
    }

    @Transactional(readOnly = true)
    public PageResponse<TransactionResponse> history(UUID walletId, int page, int size) {
        wallets.get(walletId);
        int s = size < 1 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
        // capped so the row offset (p * s) still fits in an int
        int p = Math.min(Math.max(page, 0), Integer.MAX_VALUE / s);
        // id is a tie-breaker so equal timestamps still page deterministically
        Sort sort = Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id"));
        Page<LedgerEntry> result = ledger.findByWalletId(walletId, PageRequest.of(p, s, sort));
        return new PageResponse<>(result.map(TransactionResponse::from).getContent(), p, s, result.getTotalElements());
    }
}
