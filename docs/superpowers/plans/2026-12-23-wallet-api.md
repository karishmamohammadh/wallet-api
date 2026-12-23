# Wallet API Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A Spring Boot REST backend for wallets (create, deposit, withdraw, transfer, history, monthly expense summary) that is safe under retries and concurrency and publishes an event for every money movement.

**Architecture:** One Spring Boot service with a PostgreSQL ledger. Each wallet row carries a `@Version` for optimistic locking. Money-moving requests are made idempotent with an `Idempotency-Key` stored in Redis. Every movement also writes a row to an `outbox_events` table in the same database transaction; a ShedLock-guarded scheduler relays unpublished rows to Kafka.

**Tech Stack:** Java 17, Spring Boot 3.3.x, Maven, Spring Data JPA, PostgreSQL 16, Flyway, Spring Data Redis (Lettuce), Spring Kafka, ShedLock, springdoc-openapi, JUnit 5, Mockito, Testcontainers (PostgreSQL, Redis, Kafka), Docker Compose.

**Spec:** No separate spec file. The design below was agreed in chat on 2026-12-23: "Wallet API / Expense Tracker", minimum version first, then idempotency, outbox + Kafka, Redis, expense summary.

## Global Constraints

- Work only inside `/home/karishma/WalletAPI`. Never touch `/home/karishma/karishmagitws/issuer-core`.
- Base package: `com.karishma.wallet`. Maven `groupId` `com.karishma`, `artifactId` `wallet-api`.
- Money is a `long` in minor units (paise), field name `amountMinor` / `balanceMinor`. Never `double`/`float`. Currency is the constant `"INR"`.
- IDs are `java.util.UUID`.
- Errors use Spring `ProblemDetail` (RFC 7807) with a stable `code` property.
- Every commit message is a plain conventional message. **No `Co-Authored-By` trailer** (user rule).
- Tests first (TDD). Integration tests use Testcontainers, never a locally installed database.
- Every task ends with `./mvnw -q test` green before its commit.

## API Contract (decided here, used by all tasks)

| Method + path | Body / query | Success | Errors |
|---|---|---|---|
| `POST /wallets` | `{ownerName}` | 201 `WalletResponse` | 400 |
| `GET /wallets/{id}` | | 200 `WalletResponse` | 404 `WALLET_NOT_FOUND` |
| `POST /wallets/{id}/deposit` | `{amountMinor}` + `Idempotency-Key` | 200 `TransactionResponse` | 400, 404 |
| `POST /wallets/{id}/withdraw` | `{amountMinor, category}` + `Idempotency-Key` | 200 `TransactionResponse` | 400, 404, 422 `INSUFFICIENT_FUNDS` |
| `POST /transfers` | `{fromWalletId, toWalletId, amountMinor}` + `Idempotency-Key` | 200 `TransferResponse` | 400, 404, 422 |
| `GET /wallets/{id}/transactions?page=0&size=20` | | 200 `PageResponse<TransactionResponse>` newest first | 404 |
| `GET /wallets/{id}/summary?month=2026-12` | | 200 `SummaryResponse` | 400, 404 |

DTOs (Java records): `WalletResponse(UUID id, String ownerName, long balanceMinor, String currency)`; `TransactionResponse(UUID id, UUID walletId, EntryType type, long amountMinor, String category, UUID counterpartyWalletId, Instant createdAt)`; `TransferResponse(UUID transferId, long fromBalanceMinor, long toBalanceMinor)`; `SummaryResponse(String month, long totalSpentMinor, List<CategoryTotal> byCategory)`; `CategoryTotal(String category, long totalMinor)`; `PageResponse<T>(List<T> items, int page, int size, long totalItems)`.

`EntryType` enum: `DEPOSIT, WITHDRAWAL, TRANSFER_OUT, TRANSFER_IN`.

## Review Focus

1. Amount `0`, negative, or larger than `Long.MAX_VALUE - balance` (overflow): expect 400 `INVALID_AMOUNT`, balance unchanged. (Task 3)
2. Transfer where `fromWalletId == toWalletId`: expect 400 `SAME_WALLET`, no ledger rows. (Task 4)
3. Transfer to or from a wallet that does not exist: expect 404 and no money moved from the existing wallet. (Task 4)
4. Same `Idempotency-Key` reused with a different body: expect 422 `IDEMPOTENCY_KEY_REUSED`, not a replay of the old result. (Task 7)
5. Opposite transfers A to B and B to A at the same time: expect both finish (retry on conflict), total money unchanged, no deadlock. (Task 6)

## File Structure

```
WalletAPI/
  pom.xml, mvnw, docker-compose.yml, README.md, .gitignore
  src/main/resources/application.yml
  src/main/resources/db/migration/V1__schema.sql
  src/main/java/com/karishma/wallet/
    WalletApplication.java
    wallet/   Wallet.java, WalletRepository.java, WalletService.java, WalletController.java, dto/*
    ledger/   LedgerEntry.java, EntryType.java, LedgerRepository.java, HistoryService.java, SummaryService.java
    transfer/ TransferService.java, TransferController.java
    idempotency/ IdempotencyStore.java, IdempotencyFilter.java
    outbox/   OutboxEvent.java, OutboxRepository.java, OutboxRelay.java
    error/    WalletException subclasses, ApiExceptionHandler.java
    config/   ShedLockConfig.java, OpenApiConfig.java
  src/test/java/com/karishma/wallet/   (mirrors main) + support/IntegrationTestBase.java
```

---

### Task 1: Project scaffold, schema, containers

**Files:**
- Create: `pom.xml`, `docker-compose.yml`, `.gitignore`, `src/main/resources/application.yml`, `src/main/resources/db/migration/V1__schema.sql`, `WalletApplication.java`, `src/test/java/com/karishma/wallet/support/IntegrationTestBase.java`, `src/test/java/com/karishma/wallet/WalletApplicationTests.java`

**Interfaces:**
- Produces: `abstract class IntegrationTestBase` (annotated `@SpringBootTest(webEnvironment = RANDOM_PORT)`, starting static Testcontainers `PostgreSQLContainer`, `GenericContainer` redis:7, `KafkaContainer`, wiring them with `@DynamicPropertySource`; exposes `TestRestTemplate rest` and `JdbcTemplate jdbc`). Every later integration test extends it.
- Produces: tables `wallets(id uuid pk, owner_name text not null, balance_minor bigint not null check (balance_minor >= 0), version bigint not null, created_at timestamptz not null)`, `ledger_entries(id uuid pk, wallet_id uuid not null references wallets, type text not null, amount_minor bigint not null check (amount_minor > 0), category text, counterparty_wallet_id uuid, transfer_id uuid, created_at timestamptz not null)` with index on `(wallet_id, created_at desc)`, `outbox_events(id uuid pk, aggregate_id uuid not null, type text not null, payload jsonb not null, created_at timestamptz not null, published_at timestamptz)` with partial index on `published_at is null`, and the ShedLock table `shedlock(name varchar(64) pk, lock_until timestamp not null, locked_at timestamp not null, locked_by varchar(255) not null)`.

- [ ] **Step 1: Write the failing test** `WalletApplicationTests.contextLoadsAndFlywayCreatesTables`: extends `IntegrationTestBase`, asserts `jdbc.queryForObject("select count(*) from information_schema.tables where table_name in ('wallets','ledger_entries','outbox_events','shedlock')", Integer.class)` equals `4`.
- [ ] **Step 2: Run** `./mvnw -q test -Dtest=WalletApplicationTests`. Expected: FAIL (no project yet).
- [ ] **Step 3: Generate the project** (Spring Initializr with Java 17, Maven, Boot 3.3.x, dependencies: Web, Validation, Data JPA, PostgreSQL, Flyway, Data Redis, Spring for Apache Kafka, Actuator, Testcontainers), add `shedlock-spring`, `shedlock-provider-jdbc-template`, `springdoc-openapi-starter-webmvc-ui`. Write `V1__schema.sql`, `application.yml` (datasource, Redis, Kafka bootstrap from env with local defaults; `spring.jpa.hibernate.ddl-auto=validate`), and `docker-compose.yml` with `postgres:16`, `redis:7`, a single-node Kafka (KRaft) so `docker compose up -d` is enough to run the app locally.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit**: `git init`, then `git add -A && git commit -m "chore: scaffold wallet api with schema and test containers"`.

---

### Task 2: Create and fetch wallets

**Files:**
- Create: `wallet/Wallet.java`, `wallet/WalletRepository.java`, `wallet/WalletService.java`, `wallet/WalletController.java`, `wallet/dto/*`, `error/WalletNotFoundException.java`, `error/ApiExceptionHandler.java`
- Test: `wallet/WalletControllerTest.java`

**Interfaces:**
- Produces: `Wallet` JPA entity (fields per schema, `@Version long version`); `interface WalletRepository extends JpaRepository<Wallet, UUID>`; `WalletService.create(String ownerName): Wallet`, `WalletService.get(UUID id): Wallet` (throws `WalletNotFoundException(UUID)`); `ApiExceptionHandler` maps `WalletNotFoundException` to 404 `ProblemDetail` with property `code=WALLET_NOT_FOUND`.

- [ ] **Step 1: Write failing tests** in `WalletControllerTest`: `createWalletReturns201WithZeroBalance` (POST `{"ownerName":"Asha"}` expects 201, `balanceMinor==0`, `currency=="INR"`); `getUnknownWalletReturns404WithCode` (random UUID expects 404, body `code == "WALLET_NOT_FOUND"`); `blankOwnerNameReturns400`.
- [ ] **Step 2: Run** `./mvnw -q test -Dtest=WalletControllerTest`. Expected: FAIL (404 on every route).
- [ ] **Step 3: Implement** the entity, repository, service, controller and handler with the signatures above. Validate `ownerName` with `@NotBlank` on the request record.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat: create and fetch wallets`.

---

### Task 3: Deposit and withdraw with ledger

**Files:**
- Create: `ledger/LedgerEntry.java`, `ledger/EntryType.java`, `ledger/LedgerRepository.java`, `error/InsufficientFundsException.java`, `error/InvalidAmountException.java`
- Modify: `wallet/WalletService.java`, `wallet/WalletController.java`, `error/ApiExceptionHandler.java`
- Test: `wallet/WalletServiceTest.java` (Mockito unit), `wallet/DepositWithdrawIT.java`

**Interfaces:**
- Consumes: `WalletService.get`, `WalletRepository`.
- Produces: `WalletService.deposit(UUID walletId, long amountMinor): LedgerEntry`; `WalletService.withdraw(UUID walletId, long amountMinor, String category): LedgerEntry`, both `@Transactional`, each saving one `LedgerEntry` and updating the balance. `InsufficientFundsException` maps to 422 `INSUFFICIENT_FUNDS`; `InvalidAmountException` maps to 400 `INVALID_AMOUNT`. Amount rule: `amountMinor >= 1` and `Math.addExact(balance, amount)` must not overflow (catch `ArithmeticException` and throw `InvalidAmountException`).

- [ ] **Step 1: Write failing tests**: unit `withdrawMoreThanBalanceThrowsInsufficientFunds`; `depositZeroThrowsInvalidAmount`; `depositNegativeThrowsInvalidAmount`; `depositThatOverflowsLongThrowsInvalidAmount` (balance `Long.MAX_VALUE - 1`, deposit 5); IT: deposit 1000 then withdraw 300 with category `food` gives balance 700 and two ledger rows; failed withdraw leaves balance and ledger unchanged.
- [ ] **Step 2: Run** `./mvnw -q test -Dtest='WalletServiceTest,DepositWithdrawIT'`. Expected: FAIL.
- [ ] **Step 3: Implement** the signatures above, plus the two POST endpoints returning `TransactionResponse`. Idempotency header is not enforced yet (Task 7).
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat: deposit and withdraw with ledger entries`.

---

### Task 4: Atomic transfer

**Files:**
- Create: `transfer/TransferService.java`, `transfer/TransferController.java`, `error/SameWalletTransferException.java`
- Modify: `error/ApiExceptionHandler.java`
- Test: `transfer/TransferServiceTest.java`, `transfer/TransferIT.java`

**Interfaces:**
- Consumes: `WalletRepository`, `LedgerRepository`, `InsufficientFundsException`, `InvalidAmountException`, `WalletNotFoundException`.
- Produces: `TransferService.transfer(UUID from, UUID to, long amountMinor): TransferResult` (`record TransferResult(UUID transferId, long fromBalanceMinor, long toBalanceMinor)`), `@Transactional`, writing a `TRANSFER_OUT` and a `TRANSFER_IN` ledger row sharing one `transferId`. `SameWalletTransferException` maps to 400 `SAME_WALLET`.

- [ ] **Step 1: Write failing tests**: `transferMovesMoneyAndWritesTwoLedgerRows` (Asha 1000, send 300 to Ravi gives 700 and 300); `transferMoreThanBalanceReturns422AndMovesNothing`; `transferToSameWalletReturns400SameWallet` and no ledger rows exist; `transferToUnknownWalletReturns404AndSenderBalanceUnchanged`; `transferFromUnknownWalletReturns404`.
- [ ] **Step 2: Run** `./mvnw -q test -Dtest='TransferServiceTest,TransferIT'`. Expected: FAIL.
- [ ] **Step 3: Implement** `transfer`: validate amount and same-wallet first, load both wallets (404 if either is missing), debit and credit inside the single transaction.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat: atomic wallet to wallet transfer`.

---

### Task 5: Transaction history

**Files:**
- Create: `ledger/HistoryService.java`, `wallet/dto/PageResponse.java`
- Modify: `ledger/LedgerRepository.java`, `wallet/WalletController.java`
- Test: `ledger/HistoryIT.java`

**Interfaces:**
- Consumes: `LedgerRepository`, `WalletService.get`.
- Produces: `LedgerRepository.findByWalletId(UUID walletId, Pageable p): Page<LedgerEntry>`; `HistoryService.history(UUID walletId, int page, int size): PageResponse<TransactionResponse>`, newest first; `size` clamped to a maximum of 100.

- [ ] **Step 1: Write failing tests**: `historyReturnsNewestFirstAndPaginates` (25 deposits, page 0 size 10 gives 10 items, `totalItems==25`, first item is the latest); `sizeAbove100IsClampedTo100`; `historyOfUnknownWalletReturns404`.
- [ ] **Step 2: Run** `./mvnw -q test -Dtest=HistoryIT`. Expected: FAIL.
- [ ] **Step 3: Implement** with a Spring Data derived query and `Sort.by(DESC, "createdAt")`.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat: paginated transaction history`.

---

### Task 6: Concurrency safety (optimistic locking + retry)

**Files:**
- Create: `config/RetryConfig.java`
- Modify: `wallet/WalletService.java`, `transfer/TransferService.java`, `error/ApiExceptionHandler.java`
- Test: `wallet/ConcurrencyIT.java`

**Interfaces:**
- Consumes: `Wallet.version` (`@Version`), `WalletService.withdraw`, `TransferService.transfer`.
- Produces: money-moving service methods retried up to 5 times with short random back-off on `ObjectOptimisticLockingFailureException` (use `spring-retry` `@Retryable` or a small manual loop; the retry must wrap the transaction, not live inside it). After the 5th failure, respond 409 `CONCURRENT_UPDATE`.

- [ ] **Step 1: Write failing tests**: `fiftyParallelWithdrawalsNeverOverdraw` (balance 1000, 50 threads each withdraw 100: exactly 10 succeed, 40 get 422, final balance 0, ledger has exactly 10 withdrawal rows); `oppositeTransfersAtSameTimeAllFinishAndTotalIsConserved` (A to B and B to A, 25 each, A+B total before equals after, no request hangs, 10 s timeout); `lostUpdateNeverHappens` (100 parallel deposits of 10 give balance exactly 1000).
- [ ] **Step 2: Run** `./mvnw -q test -Dtest=ConcurrencyIT`. Expected: FAIL (conflicts return 500 or totals are wrong).
- [ ] **Step 3: Implement** the retry wrapper and the 409 mapping. Record the measured results (requests, threads, time) in the README in Task 10.
- [ ] **Step 4: Run** the same command **five times in a row**. Expected: PASS each time (flaky concurrency tests mean a real bug).
- [ ] **Step 5: Commit** `feat: optimistic locking with retry for concurrent updates`.

---

### Task 7: Idempotency keys (Redis)

**Files:**
- Create: `idempotency/IdempotencyStore.java`, `idempotency/IdempotencyFilter.java`, `error/IdempotencyKeyReusedException.java`, `error/MissingIdempotencyKeyException.java`
- Modify: `error/ApiExceptionHandler.java`
- Test: `idempotency/IdempotencyStoreTest.java`, `idempotency/IdempotencyIT.java`

**Interfaces:**
- Produces: `IdempotencyStore.execute(String key, String requestHash, Supplier<StoredResponse> action): StoredResponse` where `record StoredResponse(int status, String body)`. Behavior: first call runs `action` and stores `{requestHash, response}` in Redis under `idem:{key}` with a 24 h TTL; a repeat with the same hash returns the stored response without running `action`; a repeat with a different hash throws `IdempotencyKeyReusedException` (422 `IDEMPOTENCY_KEY_REUSED`). `IdempotencyFilter` applies to `POST /wallets/*/deposit`, `POST /wallets/*/withdraw` and `POST /transfers`; a missing header gives 400 `MISSING_IDEMPOTENCY_KEY`. Request hash is SHA-256 of method + path + body.
- shortcut: if the app crashes after the money moved but before Redis is written, a retry can move money twice; fix later by also storing the key in the ledger table with a unique constraint.

- [ ] **Step 1: Write failing tests**: unit `sameKeySameBodyRunsActionOnce`; unit `sameKeyDifferentBodyThrowsKeyReused`; IT `retriedTransferWithSameKeyMovesMoneyOnce` (send the same request 5 times, balances change once, all 5 responses identical); IT `sameKeyDifferentAmountReturns422`; IT `missingHeaderReturns400`; IT `tenParallelRequestsWithSameKeyMoveMoneyOnce`.
- [ ] **Step 2: Run** `./mvnw -q test -Dtest='IdempotencyStoreTest,IdempotencyIT'`. Expected: FAIL.
- [ ] **Step 3: Implement** using `StringRedisTemplate.opsForValue().setIfAbsent` to claim the key atomically before running `action` (parallel duplicates must wait or get 409 `REQUEST_IN_PROGRESS`, never run twice). Update the Task 3 and 4 tests to send an `Idempotency-Key` header.
- [ ] **Step 4: Run** `./mvnw -q test`. Expected: whole suite PASS.
- [ ] **Step 5: Commit** `feat: idempotency keys backed by redis`.

---

### Task 8: Transactional outbox and Kafka relay

**Files:**
- Create: `outbox/OutboxEvent.java`, `outbox/OutboxRepository.java`, `outbox/OutboxRelay.java`, `config/ShedLockConfig.java`
- Modify: `wallet/WalletService.java`, `transfer/TransferService.java`, `application.yml`
- Test: `outbox/OutboxIT.java`, `outbox/OutboxRelayTest.java`

**Interfaces:**
- Produces: `OutboxRepository.findTop100ByPublishedAtIsNullOrderByCreatedAtAsc(): List<OutboxEvent>`; events saved in the **same transaction** as the ledger rows with `type` one of `wallet.deposited`, `wallet.withdrawn`, `wallet.transferred`, payload JSON `{eventId, type, walletId, amountMinor, occurredAt}` (transfer adds `fromWalletId`, `toWalletId`); Kafka topic `wallet-events`, key = `aggregate_id` string; `OutboxRelay.publishPending(): int` returns the number published, scheduled every 1 s with `@Scheduled(fixedDelay = 1000)` and `@SchedulerLock(name = "outboxRelay", lockAtMostFor = "30s")`. A row gets `published_at` only after the Kafka send is acknowledged.

- [ ] **Step 1: Write failing tests**: IT `depositWritesOutboxRowInSameTransaction`; IT `failedWithdrawWritesNoOutboxRow`; IT `relayPublishesToKafkaAndMarksPublished` (consume `wallet-events` with a test consumer, expect one record whose JSON `type=="wallet.deposited"`); unit `relayLeavesRowUnpublishedWhenSendFails` (mock `KafkaTemplate` returning a failed future); IT `eventsForOneWalletArriveInOrder`; IT `kafkaDownDoesNotFailTheApiCall` (stop the broker, deposit still returns 200, row stays unpublished, publishes after the broker returns).
- [ ] **Step 2: Run** `./mvnw -q test -Dtest='OutboxIT,OutboxRelayTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** the entity, repository, the writes in the services, `ShedLockConfig` (`JdbcTemplateLockProvider` using the existing `shedlock` table), and the relay; set `spring.kafka.producer.acks=all` and `enable.idempotence=true`.
- [ ] **Step 4: Run** `./mvnw -q test`. Expected: whole suite PASS.
- [ ] **Step 5: Commit** `feat: transactional outbox with shedlock-guarded kafka relay`.

---

### Task 9: Monthly expense summary

**Files:**
- Create: `ledger/SummaryService.java`, `wallet/dto/SummaryResponse.java`, `wallet/dto/CategoryTotal.java`
- Modify: `ledger/LedgerRepository.java`, `wallet/WalletController.java`
- Test: `ledger/SummaryIT.java`

**Interfaces:**
- Produces: `LedgerRepository.sumByCategory(UUID walletId, Instant from, Instant to): List<CategoryTotal>` (JPQL `group by category`, only `WITHDRAWAL` rows, ordered by total descending); `SummaryService.summary(UUID walletId, YearMonth month): SummaryResponse` using the UTC month range `[start, nextMonthStart)`. Transfers are not counted as spending. Withdrawals without a category are grouped under `"uncategorized"`.

- [ ] **Step 1: Write failing tests**: `summaryGroupsWithdrawalsByCategory` (food 300 + food 200 + travel 100 gives total 600, food 500 first); `summaryIgnoresDepositsAndTransfers`; `summaryExcludesOtherMonths` (insert rows dated 2026-11-30T23:59:59Z and 2026-12-01T00:00:00Z, check the boundary); `invalidMonthReturns400` (`month=2026-13`); `emptyMonthReturnsZeroAndEmptyList`.
- [ ] **Step 2: Run** `./mvnw -q test -Dtest=SummaryIT`. Expected: FAIL.
- [ ] **Step 3: Implement** the query, service and endpoint.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat: monthly expense summary by category`.

---

### Task 10: Docs, Swagger, load numbers, README

**Files:**
- Create: `README.md`, `config/OpenApiConfig.java`, `docs/load-test.md`
- Modify: `wallet/*Controller.java` (add `@Operation` summaries)

**Interfaces:**
- Consumes: the finished API.
- Produces: Swagger UI at `/swagger-ui.html`; a README with the one-command start (`docker compose up -d && ./mvnw spring-boot:run`), an architecture diagram (Mermaid: client, API, PostgreSQL, Redis, outbox, relay, Kafka), the endpoint table, and a "Design decisions" section (integer paise, optimistic locking, idempotency, outbox, and the shortcut noted in Task 7).

- [ ] **Step 1: Write the test** `OpenApiIT.swaggerJsonListsAllSevenEndpoints` asserting `/v3/api-docs` contains the seven paths from the API Contract table.
- [ ] **Step 2: Run** `./mvnw -q test -Dtest=OpenApiIT`. Expected: FAIL for missing summaries or paths.
- [ ] **Step 3: Implement** the annotations and `OpenApiConfig`, then run a load test yourself (any tool, for example `hey` or `k6`) against the local app: record requests/second and p95 latency for transfers in `docs/load-test.md` with the machine and command used. **Only real, measured numbers go in the README and on the resume.**
- [ ] **Step 4: Run** `./mvnw -q test` then `docker compose up -d && ./mvnw spring-boot:run` and call each endpoint once from Swagger UI. Expected: all green, all seven calls succeed.
- [ ] **Step 5: Commit** `docs: readme, swagger and load test results`, then create a new GitHub repository named `wallet-api` and push.

---

## Resume bullets to fill in after Task 10 (use only numbers you measured)

- Built a Wallet API in Java 17 / Spring Boot 3 with deposits, withdrawals, transfers and a monthly expense summary on PostgreSQL.
- Prevented double-spend with optimistic locking and a Redis-backed `Idempotency-Key`; verified with `<N>` parallel requests in integration tests.
- Published `<N>` event types to Kafka through a Transactional Outbox with a ShedLock-guarded relay.
- Covered the service with `<N>` JUnit/Mockito/Testcontainers tests; shipped Docker Compose and Swagger docs.

## Self-Review Notes

- **Spec coverage:** create/get (T2), deposit/withdraw (T3), transfer (T4), history (T5), concurrency (T6), idempotency (T7), outbox + Kafka (T8), expense summary (T9), docs and load numbers (T10), scaffold (T1).
- **Type consistency:** `WalletService.deposit/withdraw` return `LedgerEntry`; controllers map to `TransactionResponse`. `TransferService.transfer` returns `TransferResult`, controller maps to `TransferResponse`.
- **Proportion:** about 10 tasks with signatures and test names only; no method bodies.
