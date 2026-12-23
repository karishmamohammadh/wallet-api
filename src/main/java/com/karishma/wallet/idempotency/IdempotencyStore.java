package com.karishma.wallet.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.karishma.wallet.error.IdempotencyKeyReusedException;
import com.karishma.wallet.error.RequestInProgressException;
import java.time.Duration;
import java.util.function.Supplier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Runs an action at most once per idempotency key and replays its response to repeats. */
@Component
public class IdempotencyStore {

    private static final Duration TTL = Duration.ofHours(24);
    private static final int WAIT_ATTEMPTS = 20;
    private static final long WAIT_MILLIS = 100;

    public record StoredResponse(int status, String body) {}

    /** response is null while the first request is still running. */
    private record Entry(String requestHash, StoredResponse response) {}

    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    public IdempotencyStore(StringRedisTemplate redis, ObjectMapper json) {
        this.redis = redis;
        this.json = json;
    }

    // shortcut: if the app crashes after money moved but before Redis is written, a retry can move money twice;
    // fix later by also storing the key in the ledger table with a unique constraint
    // (a 5xx after the commit also releases the key, so a retry can move money twice in that case too;
    // the leftover claim answers 409 until its TTL ends, so the risk starts when the claim is gone)
    public StoredResponse execute(String key, String requestHash, Supplier<StoredResponse> action) {
        String redisKey = "idem:" + key;
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(redisKey, write(new Entry(requestHash, null)), TTL))) {
            return awaitStored(redisKey, requestHash);
        }
        StoredResponse response;
        try {
            response = action.get();
        } catch (RuntimeException | Error e) {
            try {
                redis.delete(redisKey);
            } catch (RuntimeException deleteFailure) {
                e.addSuppressed(deleteFailure);
            }
            throw e;
        }
        if (response.status() >= 500 || response.status() == 409) {
            redis.delete(redisKey);
        } else {
            // if this write fails the claim stays, so a retry gets 409 instead of moving money again
            redis.opsForValue().set(redisKey, write(new Entry(requestHash, response)), TTL);
        }
        return response;
    }

    private StoredResponse awaitStored(String redisKey, String requestHash) {
        for (int i = 0; i < WAIT_ATTEMPTS; i++) {
            String value = redis.opsForValue().get(redisKey);
            if (value == null) {
                break; // the first request failed and released the key; the client may retry
            }
            Entry entry = read(value);
            if (!entry.requestHash().equals(requestHash)) {
                throw new IdempotencyKeyReusedException();
            }
            if (entry.response() != null) {
                return entry.response();
            }
            try {
                Thread.sleep(WAIT_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw new RequestInProgressException();
    }

    private String write(Entry entry) {
        try {
            return json.writeValueAsString(entry);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot write idempotency entry", e);
        }
    }

    private Entry read(String value) {
        try {
            return json.readValue(value, Entry.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot read idempotency entry", e);
        }
    }
}
