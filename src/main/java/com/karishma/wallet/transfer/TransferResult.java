package com.karishma.wallet.transfer;

import java.util.UUID;

public record TransferResult(UUID transferId, long fromBalanceMinor, long toBalanceMinor) {}
