# Wallet API

A REST API for wallets: deposits, withdrawals, transfers, transaction history and a monthly spending summary.
It focuses on moving money correctly when requests are concurrent, repeated or interrupted.

Java 17, Spring Boot 3.3, PostgreSQL 16, Redis 7, Kafka, Flyway, Testcontainers.

## Quick start

You need JDK 17 and Docker, with ports 8080, 5432, 6379 and 9092 free.

```bash
docker compose up -d && ./mvnw spring-boot:run
```

If the application starts before PostgreSQL is ready, run the command again.

- Swagger UI: <http://localhost:8080/swagger-ui.html>
- OpenAPI JSON: <http://localhost:8080/v3/api-docs>
- Health: <http://localhost:8080/actuator/health>

```bash
curl -X POST localhost:8080/wallets -H 'Content-Type: application/json' -d '{"ownerName":"Asha"}'

# use the id from the response; 50000 paise = INR 500
curl -X POST localhost:8080/wallets/<id>/deposit -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $(uuidgen)" -d '{"amountMinor":50000}'
```

Stop the containers with `docker compose down`.

## Architecture

```mermaid
flowchart LR
    Client -->|HTTP| API[Wallet API]
    API -->|idempotency keys| Redis[(Redis)]
    subgraph PostgreSQL
        Data[(wallets and ledger)]
        Outbox[(outbox)]
    end
    API -->|one transaction| Data
    API -->|same transaction| Outbox
    Relay[Outbox relay, one at a time via ShedLock] -->|reads unpublished events| Outbox
    Relay -->|wallet-events topic| Kafka[(Kafka)]
```

The relay is a scheduled job inside the API process, drawn separately for clarity.

## Endpoints

| Method and path | Body or query | `Idempotency-Key` | Success | Error codes |
|---|---|---|---|---|
| `POST /wallets` | `{ownerName}` | no | 201 | 400 `VALIDATION_FAILED` |
| `GET /wallets/{id}` | | no | 200 | 404 `WALLET_NOT_FOUND` |
| `POST /wallets/{id}/deposit` | `{amountMinor}` | **required** | 200 | 400 `INVALID_AMOUNT` or `VALIDATION_FAILED`, 404 `WALLET_NOT_FOUND`, and the shared codes below |
| `POST /wallets/{id}/withdraw` | `{amountMinor, category}` | **required** | 200 | 400 `INVALID_AMOUNT` or `VALIDATION_FAILED`, 404 `WALLET_NOT_FOUND`, 422 `INSUFFICIENT_FUNDS`, and the shared codes below |
| `POST /transfers` | `{fromWalletId, toWalletId, amountMinor}` | **required** | 200 | 400 `INVALID_AMOUNT`, `SAME_WALLET` or `VALIDATION_FAILED`, 404 `WALLET_NOT_FOUND`, 422 `INSUFFICIENT_FUNDS`, and the shared codes below |
| `GET /wallets/{id}/transactions` | `page=0&size=20` (size up to 100) | no | 200, newest first | 404 `WALLET_NOT_FOUND` |
| `GET /wallets/{id}/summary` | `month=2026-12` (UTC) | no | 200 | 400 `VALIDATION_FAILED`, 404 `WALLET_NOT_FOUND` |

Shared by the three endpoints that move money:

| Code | Meaning | What the client should do |
|---|---|---|
| 400 `MISSING_IDEMPOTENCY_KEY` | The header is missing or blank | Send a key |
| 409 `REQUEST_IN_PROGRESS` | The first request with this key has not finished | Retry with the same key |
| 409 `CONCURRENT_UPDATE` | The wallet was too busy; no money moved | Retry with the same key |
| 413 `PAYLOAD_TOO_LARGE` | The body is larger than 16 KB; the key was not used | Send a smaller body |
| 422 `IDEMPOTENCY_KEY_REUSED` | The key was already used for a different request | Use a new key for a new operation |

Errors use the Problem Details format with an extra `code` field. A body that cannot be read, such as
broken JSON or a fractional amount, returns 400 `VALIDATION_FAILED`. An id in the path that is not a UUID returns a 400
without a `code`.

## Design decisions

- **Integer paise.** Amounts are whole paise in a `long` (`amountMinor`), so there are no rounding errors. Overflow is
  rejected, and a database constraint stops a balance from going below zero.
- **Optimistic locking with retry.** Each wallet row has a version, so two requests cannot overwrite each other's
  balance. A conflict re-runs the whole transaction, up to 8 attempts in total with random exponential back-off, then
  returns 409 `CONCURRENT_UPDATE`. With 5 attempts, 100 simultaneous requests on one wallet still gave an
  occasional 409.
- **Idempotency in Redis.** The first request claims its key in Redis, and repeats get the stored response for 24 hours.
  The key is tied to the method, path and body. Responses with 409 or 5xx are not stored, so they can be retried.
- **Transactional outbox.** The event is saved in the same database transaction as the balance change, so neither can
  exist without the other, and a Kafka outage does not fail API calls. A relay publishes the events every second, and
  ShedLock lets only one instance do it at a time. The event types are `wallet.deposited`, `wallet.withdrawn` and
  `wallet.transferred`.

## Known limitations

- **No authentication or authorization; do not expose it to a network.**
- **A retry can, in rare cases, move money twice.** The idempotency claim exists only in Redis. If the money is
  committed but the request then fails with a 5xx, or the claim is lost from Redis, a retry with the same key runs again.
  The fix would be to store the key in the ledger table with a unique constraint.
- **A key can stay blocked.** After a crash or a lost Redis reply, a key can answer 409 `REQUEST_IN_PROGRESS` for up to 24 h.
- **Kafka delivery is at least once.** Consumers must ignore repeated events by `eventId`.
- **Transfer events are keyed by the source wallet.** They are in order with the sender's other events, not the receiver's.
- **The relay publishes fewer than 100 events per second.** It measured about 78, far below the API's transfer rate, so
  a long burst of traffic delays events.
- **One permanently rejected event blocks every event behind it.** There is no dead-letter handling.
- **Published outbox rows are never deleted,** so the table keeps growing.
- **Ordering uses the application clock.** `created_at` orders both history and events, so clock differences between
  instances can change the order.
- **The `wallet-events` topic is not created by the application.** It relies on the broker's automatic topic creation.

## Performance

On one laptop running the API, its dependencies and the load generator, with 32 concurrent clients:

| Scenario | Requests/s | p95 | p99 | Errors |
|---|---|---|---|---|
| 200 wallets, two runs | 1,240 and 1,324 | 68 and 65 ms | 137 and 132 ms | one 409 in 154,122 requests |
| 5 wallets (contended) | 240 | 500 ms | 3,348 ms | 0.6% returned 409 |

No money was lost or created in any run. See [docs/load-test.md](docs/load-test.md) for the setup and full results.

## Tests

```bash
./mvnw test                        # everything
./mvnw test -Dtest=ConcurrencyIT   # one class
```

There are 82 tests. Docker must be running: classes ending in `IT` use Testcontainers to start their own PostgreSQL,
Redis and Kafka, so `docker compose` is not needed. They cover 50 parallel withdrawals, 100 parallel deposits,
50 opposite transfers and 10 parallel requests with the same idempotency key.
