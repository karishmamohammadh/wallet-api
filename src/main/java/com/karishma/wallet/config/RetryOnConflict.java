package com.karishma.wallet.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;

/**
 * Re-runs the whole transaction when another request changed the same wallet; the last conflict is rethrown.
 * 8 attempts because 5 still gave an occasional 409 with 100 simultaneous requests on one wallet.
 * No maxDelay: a cap makes many waiters wake at the same moment. Longest total wait is about 5 s.
 *
 * <p>Warning: do not call from inside another @Transactional method. The conflict would then
 * appear only when the outer transaction commits, after this retry has finished, so nothing is retried.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Retryable(retryFor = ObjectOptimisticLockingFailureException.class, maxAttempts = 8,
        backoff = @Backoff(delay = 20, multiplier = 2, random = true))
public @interface RetryOnConflict {}
