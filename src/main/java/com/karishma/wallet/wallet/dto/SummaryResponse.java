package com.karishma.wallet.wallet.dto;

import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

public record SummaryResponse(UUID walletId, YearMonth month, long totalMinor, List<CategoryTotal> categories) {}
