package com.karishma.wallet.wallet.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

public record SummaryResponse(UUID walletId, @Schema(type = "string", example = "2026-12") YearMonth month,
        long totalMinor, List<CategoryTotal> categories) {}
