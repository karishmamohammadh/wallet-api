package com.karishma.wallet.transfer;

import java.util.UUID;

public record TransferRequest(UUID fromWalletId, UUID toWalletId, long amountMinor) {}
