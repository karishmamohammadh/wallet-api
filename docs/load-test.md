# Load test: `POST /transfers`

Measured on 24 December 2026. These are laptop numbers, useful for comparing changes, not a production capacity claim.

## Setup

| | |
|---|---|
| Machine | Laptop, 13th Gen Intel Core i5-1345U (12 logical CPUs), 15 GiB RAM, on battery with the `powersave` governor |
| OS / runtime | Linux 6.8, Java 17, Docker 28.1.1 |
| Application | One instance, default settings, started with `./mvnw spring-boot:run` (its Maven plugin ran the JVM with `-XX:TieredStopAtLevel=1`, so without the C2 compiler) |
| Dependencies | PostgreSQL 16, Redis 7 and Kafka 3.7.0 from `docker-compose.yml`, on the same machine |
| Load generator | Small Java 17 `HttpClient` program, also on the same machine, so it competes for CPU |

Each of 32 threads sends one transfer, waits for the response, then sends the next. Every request picks two different
random wallets, a random amount of 1 to 100 paise and a new `Idempotency-Key`. The generator does not retry.
Each run creates its own wallets with a balance of 1,000,000,000 paise, warms up for 15 s (not counted), then measures for 60 s.

The generator is a throwaway program and is not in this repository. Commands, in the order they were run:

```bash
docker compose up -d
./mvnw spring-boot:run
# arguments: wallets, concurrency, warm-up seconds, measured seconds
java LoadTest.java 200 32 15 60   # run 1
java LoadTest.java 5 32 15 60     # run 2, contended
java LoadTest.java 200 32 15 60   # run 3
```

## Results

Latency covers all responses, including errors.

| Run | Wallets | Requests | Requests/s | p50 | p95 | p99 | Max | 200 | 409 `CONCURRENT_UPDATE` | Other errors |
|---|---|---|---|---|---|---|---|---|---|---|
| 1 | 200 | 74,505 | 1,240 | 18.5 ms | 67.7 ms | 137.4 ms | 3,107.5 ms | 74,504 | 1 | 0 |
| 2 (contended) | 5 | 14,919 | 240 | 6.9 ms | 499.8 ms | 3,347.6 ms | 4,798.4 ms | 14,829 | 90 (0.6%) | 0 |
| 3 | 200 | 79,617 | 1,324 | 17.2 ms | 64.8 ms | 132.2 ms | 1,041.6 ms | 79,617 | 0 | 0 |

**Money conservation:** after every run the sum of that run's wallet balances was exactly what it was before.
After all runs, the 435,139 ledger entries also added up to the wallet balances, with a difference of 0.

## What the numbers show

- With 32 clients on only 5 wallets, throughput fell and tail latency rose sharply, which fits conflicting requests
  waiting in exponential back-off. The number of retries was not measured. 0.6% of requests used all 8 attempts and got a 409.
- **The outbox relay is much slower than the API.** After the runs, 217,773 events had been written and only 14,109
  published. With no API traffic, the relay published 4,700 events in about 60 s, roughly 78 per second. It sends at most 100
  events per run, one at a time, with 1 s between runs, so it always stays below 100 per second. Under sustained load
  above that, events are not lost but reach Kafka later and later.
