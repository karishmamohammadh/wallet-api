package com.karishma.wallet.transfer;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record TransferRequest(@NotNull UUID fromWalletId, @NotNull UUID toWalletId, long amountMinor) {}
