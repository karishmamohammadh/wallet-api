package com.karishma.wallet.ledger;

import com.karishma.wallet.wallet.dto.CategoryTotal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LedgerRepository extends JpaRepository<LedgerEntry, UUID> {

    Page<LedgerEntry> findByWalletId(UUID walletId, Pageable pageable);

    @Query("""
            select new com.karishma.wallet.wallet.dto.CategoryTotal(coalesce(e.category, 'uncategorized'), sum(e.amountMinor))
            from LedgerEntry e
            where e.walletId = :walletId and e.type = com.karishma.wallet.ledger.EntryType.WITHDRAWAL
              and e.createdAt >= :from and e.createdAt < :to
            group by coalesce(e.category, 'uncategorized')
            order by sum(e.amountMinor) desc, coalesce(e.category, 'uncategorized')
            """)
    List<CategoryTotal> sumByCategory(@Param("walletId") UUID walletId, @Param("from") Instant from,
            @Param("to") Instant to);
}
