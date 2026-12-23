package com.karishma.wallet.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.retry.annotation.EnableRetry;

// Must run outside the transaction advice (LOWEST_PRECEDENCE) so each attempt gets a fresh transaction.
@Configuration
@EnableRetry(order = Ordered.LOWEST_PRECEDENCE - 1)
public class RetryConfig {}
