package com.karishma.wallet.wallet.dto;

// category is only used by withdrawals; amount is range-checked in the service (INVALID_AMOUNT).
public record AmountRequest(long amountMinor, String category) {}
