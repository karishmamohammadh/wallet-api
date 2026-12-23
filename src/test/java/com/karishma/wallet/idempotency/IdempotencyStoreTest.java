package com.karishma.wallet.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.karishma.wallet.error.IdempotencyKeyReusedException;
import com.karishma.wallet.error.RequestInProgressException;
import com.karishma.wallet.idempotency.IdempotencyStore.StoredResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

class IdempotencyStoreTest {

    private static final Duration TTL = Duration.ofHours(24);

    private final Map<String, String> data = new ConcurrentHashMap<>();
    private final AtomicInteger runs = new AtomicInteger();
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private IdempotencyStore store;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.setIfAbsent(anyString(), anyString(), eq(TTL)))
                .thenAnswer(i -> data.putIfAbsent(i.getArgument(0), i.getArgument(1)) == null);
        when(ops.get(any())).thenAnswer(i -> data.get(i.<String>getArgument(0)));
        doAnswer(i -> data.put(i.getArgument(0), i.getArgument(1))).when(ops).set(anyString(), anyString(), eq(TTL));
        when(redis.delete(anyString())).thenAnswer(i -> data.remove(i.<String>getArgument(0)) != null);
        store = new IdempotencyStore(redis, new ObjectMapper());
    }

    private Supplier<StoredResponse> respond(int status) {
        return () -> new StoredResponse(status, "run " + runs.incrementAndGet());
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 400, 404, 422})
    void sameKeySameBodyRunsActionOnce(int status) {
        StoredResponse first = store.execute("k", "hash", respond(status));
        StoredResponse second = store.execute("k", "hash", respond(status));
        assertThat(first).isEqualTo(new StoredResponse(status, "run 1"));
        assertThat(second).isEqualTo(first);
        assertThat(runs).hasValue(1);
        assertThat(data).containsOnlyKeys("idem:k");
    }

    @Test
    void sameKeyDifferentBodyThrowsKeyReused() {
        store.execute("k", "hash", respond(200));
        assertThatThrownBy(() -> store.execute("k", "other", respond(200)))
                .isInstanceOf(IdempotencyKeyReusedException.class);
        assertThat(runs).hasValue(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {409, 500, 503})
    void conflictAndServerErrorAreNotStored(int status) {
        store.execute("k", "hash", respond(status));
        assertThat(store.execute("k", "hash", respond(200))).isEqualTo(new StoredResponse(200, "run 2"));
    }

    @Test
    void failingActionReleasesTheKey() {
        assertThatThrownBy(() -> store.execute("k", "hash", () -> {
            throw new IllegalStateException("boom");
        })).hasMessage("boom");
        assertThat(store.execute("k", "hash", respond(200)).status()).isEqualTo(200);
    }

    @Test
    void duplicateWhileFirstIsRunningNeverRunsAction() {
        // The nested call is a duplicate that arrives before the first one has finished.
        StoredResponse first = store.execute("k", "hash", () -> {
            assertThatThrownBy(() -> store.execute("k", "hash", respond(200)))
                    .isInstanceOf(RequestInProgressException.class);
            return respond(200).get();
        });
        assertThat(first.body()).isEqualTo("run 1");
        assertThat(runs).hasValue(1);
    }

    @Test
    void failedReleaseDoesNotHideTheOriginalError() {
        IllegalStateException original = new IllegalStateException("boom");
        RuntimeException redisDown = new RuntimeException("redis down");
        when(redis.delete(anyString())).thenThrow(redisDown);
        assertThatThrownBy(() -> store.execute("k", "hash", () -> {
            throw original;
        })).isSameAs(original).hasSuppressedException(redisDown);
    }
}
