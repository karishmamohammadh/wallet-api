package com.karishma.wallet.ledger;

import com.karishma.wallet.wallet.WalletService;
import com.karishma.wallet.wallet.dto.CategoryTotal;
import com.karishma.wallet.wallet.dto.SummaryResponse;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SummaryService {

    private final LedgerRepository ledger;
    private final WalletService wallets;

    public SummaryService(LedgerRepository ledger, WalletService wallets) {
        this.ledger = ledger;
        this.wallets = wallets;
    }

    @Transactional(readOnly = true)
    public SummaryResponse summary(UUID walletId, YearMonth month) {
        wallets.get(walletId);
        Instant from = month.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant to = month.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        List<CategoryTotal> rows = ledger.sumByCategory(walletId, from, to);
        long total = rows.stream().mapToLong(CategoryTotal::totalMinor).sum();
        return new SummaryResponse(walletId, month, total, rows);
    }
}
