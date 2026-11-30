# PayLedger

[![CI](https://github.com/HardikDaunderiya/Payment-ledger/actions/workflows/ci.yml/badge.svg)](https://github.com/HardikDaunderiya/Payment-ledger/actions/workflows/ci.yml)

A payment-processing backend with a double-entry ledger. It handles the failure modes of money
movement: a client retrying a request must not charge twice, concurrent requests must not
overspend an account, and a slow or failing bank must not lose or hang a payment.

**Java 21 · Spring Boot 3.3 · PostgreSQL · Kafka · Resilience4j · Micrometer/Prometheus · Testcontainers · Docker**

## What it guarantees

| Guarantee | How | Tested by |
|-----------|-----|-----------|
| The books always balance | Every movement is posted through one `LedgerService`, which rejects entries that don't sum to zero. Money from outside the system enters via an `EXTERNAL_CLEARING` account. | Checked after every integration test across the whole database |
| A retried request never charges twice | `Idempotency-Key` on every payment call. The key is claimed with `INSERT … ON CONFLICT DO NOTHING`; the ledger posting and the stored response commit in the same transaction; repeats get the stored response. | Replay test; 10 parallel requests with one key → 1 transaction |
| No double spend under concurrency | Optimistic locking (`@Version`) on accounts and payments. A request that loses a race is re-run from scratch on fresh data. | 30 parallel ₹10 authorizations on ₹100 → exactly 10 succeed. With `@Version` removed, all 30 succeed, and the test catches it. |
| A capture's settlement event is never lost | Transactional outbox: the event is written in the capture's transaction and published to Kafka by a relay. | Relay unit tests; verified by stopping Kafka mid-flow (capture succeeds, payment settles after Kafka returns) |
| A failing settlement is never silently dropped | 3 in-process retries × 3 Kafka deliveries, then the dead-letter topic with the original event and the exception. | `SettlementIT` |
| An issuer outage doesn't pile up retries | Circuit breaker. While open, payments go to `PENDING_SETTLEMENT` without calling the issuer. | `SettlementIT` |

## Architecture

```mermaid
flowchart LR
    C([Client]) -->|"REST + Idempotency-Key"| API

    subgraph APP["PayLedger (Spring Boot)"]
        API["Payment / Account API"] --> SVC["PaymentService<br/>idempotency + optimistic-lock retry"]
        RELAY["OutboxRelay"]
        LISTENER["SettlementListener"] --> GW["IssuerGateway<br/>Retry + CircuitBreaker"]
    end

    SVC -->|"ledger entries, balances, outbox event<br/>(one DB transaction)"| PG[("PostgreSQL")]
    RELAY -->|"poll unpublished events"| PG
    RELAY -->|publish| T[["payledger.transactions"]]
    T --> LISTENER
    GW --> ISSUER["Issuer (stub)"]
    LISTENER -->|"SETTLED / PENDING_SETTLEMENT"| PG
    LISTENER -->|"after 3 failed deliveries"| DLT[["payledger.transactions.DLT"]]
```

### Payment lifecycle

```mermaid
stateDiagram-v2
    [*] --> AUTHORIZED: authorize
    AUTHORIZED --> REVERSED: reverse
    AUTHORIZED --> CAPTURED: capture
    CAPTURED --> SETTLED: issuer settles
    CAPTURED --> PENDING_SETTLEMENT: circuit breaker open
    PENDING_SETTLEMENT --> SETTLED: issuer settles
    CAPTURED --> REFUNDED: refund
    SETTLED --> REFUNDED: refund
    PENDING_SETTLEMENT --> REFUNDED: refund
```

Any other move is rejected with `409 INVALID_STATE`.

### Money movements

Every operation posts balanced double-entry legs. A user has two accounts: **available** (spendable) and **held** (reserved by authorizations). Amounts are integer minor units (paise/cents), never floating point.

| Operation | Debit | Credit |
|-----------|-------|--------|
| Fund (test helper) | `EXTERNAL_CLEARING` | user available |
| Authorize | user available | user held |
| Capture | user held | merchant |
| Reverse (before capture) | user held | user available |
| Refund (after capture) | merchant | user available |

A partial capture also releases the uncaptured remainder from held back to available.

## Run it

You need Java 21 and Docker.

```bash
docker compose up -d     # Postgres on :5434, Kafka on :9094
./gradlew bootRun        # API on :8081
```

Then open **http://localhost:8081/swagger-ui.html**, or run the demo:

```bash
scripts/demo.sh          # needs curl and jq
```

The demo creates accounts, authorizes, replays the same request to show idempotency, captures and
waits for settlement, fires 20 concurrent authorizations at a balance that covers 10, then makes the
issuer fail to show the retries, the dead-letter topic and the circuit breaker, and prints the metrics.

To run the API in Docker as well:

```bash
docker compose --profile app up --build
```

Host ports avoid clashing with local installs and can be changed with `PAYLEDGER_DB_PORT`,
`PAYLEDGER_KAFKA_PORT` and `PAYLEDGER_APP_PORT`. The app reads `DB_URL`, `DB_USER`, `DB_PASSWORD`,
`KAFKA_BOOTSTRAP_SERVERS` and `SERVER_PORT` (or `PORT`). For hosted Postgres and Kafka it also reads
`DB_POOL_SIZE`, `KAFKA_TOPIC_PARTITIONS`, `KAFKA_CREATE_TOPICS`, `HEALTH_SHOW_DETAILS` and Spring
Boot's `SPRING_KAFKA_SSL_*` settings.

## Web console

A React console in [`frontend/`](frontend) makes the guarantees visible:

- **Overview** opens with the ledger equation: money in + available + held + merchants **= ₹0.00**, live from the API.
- **Payments** lists payments and creates new ones. Each request shows its idempotency key, and **Send again with same key** proves a retry doesn't charge twice.
- **Payment detail** walks authorize → capture → settle / refund / reverse and draws every ledger posting as debit account → amount → credit account.
- **Accounts** creates users and merchants, adds test funds, and lists each account's ledger entries.
- **Resilience lab** makes the issuer fail, races concurrent authorizations against one balance, and follows a test capture to settled, pending or dead-lettered.

```bash
cd frontend
npm install
npm run dev          # http://localhost:5180, talks to the API on :8081 through Vite's proxy
npm run dev:mock     # http://localhost:5199, no backend needed: an in-browser mock with sample data
npm test             # unit tests, including the mock backend's ledger rules
```

## Deploy

[`docs/DEPLOY.md`](docs/DEPLOY.md) puts PayLedger on free tiers with no credit card: the console on
Vercel, the API on Render, Postgres on Neon, Kafka on Aiven. The API ships as a GraalVM native image
(`Dockerfile.native`) because Render's free plan has a tenth of a CPU. CI compiles it, runs the demo
script against it, publishes it to GitHub's container registry and triggers the Render deploy.

## API

All payment calls require an `Idempotency-Key` header. Full schemas are in Swagger.

| Method | Path | |
|--------|------|-|
| `POST` | `/api/v1/accounts` | Create a merchant, or a user (creates the available + held pair) |
| `POST` | `/api/v1/accounts/{id}/fund` | Add test funds to a user |
| `GET` | `/api/v1/accounts/{id}` | Balance (available and held for users) |
| `GET` | `/api/v1/accounts/{id}/ledger` | Ledger entries |
| `POST` | `/api/v1/payments/authorize` | Place a hold |
| `POST` | `/api/v1/payments/{id}/capture` | Capture (optionally less than authorized) |
| `POST` | `/api/v1/payments/{id}/refund` | Refund a captured payment (optionally partial) |
| `POST` | `/api/v1/payments/{id}/reverse` | Void an authorization |
| `GET` | `/api/v1/payments` | Recent payments, newest first |
| `GET` | `/api/v1/payments/{id}` | A payment with every ledger posting it caused |
| `GET` | `/api/v1/accounts` | All accounts (users as available + held pairs) |
| `GET` | `/api/v1/stats` | Counts by status, volumes, balance by account kind, unbalanced transactions |
| `GET` | `/api/v1/transactions/{id}` | Any transaction |
| `GET`/`PUT` | `/api/v1/demo/issuer` | Demo only: stub issuer latency and failure rate |
| `POST` | `/api/v1/demo/issuer/breaker/reset` | Demo only: reset the circuit breaker |

Errors always look like `{"error": {"code": "INSUFFICIENT_FUNDS", "message": "…"}}`. Codes include
`INSUFFICIENT_FUNDS` (422), `CURRENCY_MISMATCH` (422), `INVALID_STATE` (409),
`IDEMPOTENCY_CONFLICT` (409), `IDEMPOTENCY_IN_PROGRESS` (409), `CONCURRENT_MODIFICATION` (409),
`ACCOUNT_NOT_FOUND` / `TRANSACTION_NOT_FOUND` (404) and `VALIDATION_FAILED` (400).

## Tests

```bash
./gradlew test             # unit tests, no Docker needed
./gradlew integrationTest  # the PRD scenarios on real Postgres + Kafka (Testcontainers)
./gradlew build            # both, plus the jar. This is what CI runs.
```

The integration tests drive the running app over HTTP:

- authorize → capture moves money through held to the merchant
- replaying a request, and 10 parallel requests with one key, each post once
- reusing a key with a different body is rejected
- 30 concurrent authorizations against a balance for 10 → exactly 10 succeed
- refund after capture and reverse before capture restore the balance
- capture → Kafka → settled
- an issuer failing every call → the event lands on the dead-letter topic
- sustained failure opens the circuit breaker → payments parked in `PENDING_SETTLEMENT`, issuer not called

CI ([`.github/workflows/ci.yml`](.github/workflows/ci.yml)) runs `./gradlew build` on every push to
`main` and every pull request, then builds the Docker image.

## Observability

- `/actuator/health`: database, disk space and the issuer circuit breaker. An open breaker shows in
  the details but doesn't mark the app DOWN; an issuer outage is not a reason to restart the app.
- `/actuator/prometheus`:
  - `payledger_payments_total{status}`
  - `payledger_settlement_total{result=settled|deferred|skipped|failed|dlq}`
  - `payledger_issuer_settle_seconds{outcome}`
  - Resilience4j breaker metrics
- `/actuator/circuitbreakers`: breaker state and counts
- Log lines carry `[txn=<payment id> key=<idempotency key>]`, so one payment's story can be grepped end to end.

## Design decisions and limitations

[`DECISIONS.md`](DECISIONS.md) records every design choice, the alternatives considered, and the
open questions. The main known limitations:

- Payments parked in `PENDING_SETTLEMENT` are not yet re-sent to the issuer automatically.
- The `/demo` endpoints are unauthenticated and always enabled, including on the public demo.
- Idempotency keys never expire.
- There is no authentication; it's out of scope for this project.

## Project layout

```
src/main/java/com/hardik/payledger/
  account/       accounts, funding, balances
  ledger/        LedgerService: the only place balances change
  payment/       authorize / capture / refund / reverse
  transaction/   transaction records, state machine, events
  idempotency/   Idempotency-Key storage and replay
  outbox/        transactional outbox and Kafka relay
  settlement/    Kafka consumer, issuer stub, Resilience4j gateway
  common/        errors, money helpers, optimistic-lock retry
  config/        Kafka, OpenAPI, web, scheduling, native-image hints
src/main/resources/db/migration/   Flyway migrations
src/test/java/.../it/              Testcontainers integration tests
scripts/demo.sh                    end-to-end demo
scripts/deploy-render.sh           CI's Render deploy: hook, wait for the new commit, retry
frontend/                          React web console (live API or in-browser mock)
Dockerfile, Dockerfile.native      JVM image (compose) and native image (hosted)
render.yaml, frontend/vercel.json  free-tier hosting config; steps in docs/DEPLOY.md
```
