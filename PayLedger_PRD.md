# PayLedger — Product Requirements Document & Build Plan

**One-liner:** A backend payment-processing service with a double-entry ledger that handles the hard correctness problems of money movement — idempotent retries, no double-spend under concurrency, and reliable event-driven settlement.

**Stack:** Java 21 · Spring Boot 3 · PostgreSQL · Apache Kafka · Redis · Docker
**Target build time:** 3–4 focused days
**Owner:** Hardik Daunderiya

---

## 0. How to use this doc

This is both a spec and a checklist. To start a fresh build chat, paste this whole file and say something like:
> "Here's my PRD for PayLedger. Help me scaffold Day 1 — Spring Boot 3 project on Java 21 with Postgres, Flyway, and the account/ledger domain."

Build in the order of Section 13. Each day ends with something that runs and is tested. If you run short on time, use the **Scope Tiers** (Section 3) to cut from the outside in — never ship a resume bullet you haven't built (Section 15 tells you which bullet maps to what).

---

## 1. Problem & context

Payment systems fail in specific, expensive ways:
- A client retries a request after a timeout and gets **charged twice**.
- Two requests hit the same account at once and it goes **negative** (double-spend / lost update).
- A downstream bank/issuer is slow or down and the caller either **hangs** or **loses** the transaction.
- The books don't balance and no one can explain where the money went.

PayLedger is a deliberately small service that solves these correctly: every movement is recorded as balanced double-entry, every mutating call is idempotent, balances are concurrency-safe, and settlement is an asynchronous, retryable event stream with a dead-letter path and a circuit breaker over the (stubbed) issuer.

**Why this shape:** it mirrors the core concerns of a real card/payments platform (authorization → capture → settlement, reliability, controls) without needing a real bank, PCI scope, or a UI.

---

## 2. Goals & non-goals

**Goals**
- Correct double-entry ledger; balances always reconcile.
- Exactly-once posting under duplicate requests (idempotency keys).
- No double-spend under concurrent requests (optimistic locking).
- Authorization lifecycle: authorize → capture → refund / reverse.
- Event-driven settlement with retry, dead-letter topic, and a circuit breaker.
- Real tests (unit + integration with Testcontainers), observability, and CI.

**Non-goals (explicitly out of scope)**
- Real bank/issuer integration, real card networks, PCI compliance.
- Authentication/authorization beyond a simple API key placeholder.
- Frontend / UI.
- Multi-currency FX conversion (single currency per transaction; reject mismatches).
- Horizontal scaling / Kubernetes / multi-region.

---

## 3. Scope tiers (cut from the outside in)

| Tier | Contents | Maps to resume |
|------|----------|----------------|
| **Core (must build)** | Accounts + balances, double-entry posting, authorize/capture/refund/reverse, idempotency keys, optimistic locking, Testcontainers integration tests | Resume bullet 1 (double-entry, idempotency, optimistic locking, exactly-once, no double-spend) |
| **Full (target)** | + Kafka settlement events, retry + dead-letter topic, Resilience4j circuit breaker over stubbed issuer, Actuator/Prometheus metrics, GitHub Actions CI | Resume bullet 2 (Kafka, DLQ, Resilience4j, JUnit+Testcontainers, metrics, CI) |
| **Stretch (nice-to-have)** | Redis-backed in-flight idempotency lock + per-account velocity limit, Grafana dashboard, k6 load test producing a real p99/throughput number | The measured metric you add to the resume later |

If Day 4 gets tight, drop Stretch first, then trim the **Full** bullet on the resume to match what shipped. Never leave a claim standing over missing code.

---

## 4. Domain model & invariants

**Account kinds** (double-entry needs counterparties):
- `USER_AVAILABLE` — a user's spendable balance.
- `USER_HELD` — funds reserved by an authorization, not yet captured.
- `MERCHANT` — receives captured funds.
- `EXTERNAL_CLEARING` — represents money entering/leaving the system (used to seed/fund).

A "user" owns a `USER_AVAILABLE` + `USER_HELD` pair (same `owner_ref`).

**Money movements (all balanced, each transaction's legs sum to zero):**
- **Fund/top-up** (test setup): DEBIT `EXTERNAL_CLEARING`, CREDIT `USER_AVAILABLE`.
- **Authorize**: DEBIT `USER_AVAILABLE`, CREDIT `USER_HELD` → status `AUTHORIZED`. (Available drops immediately → prevents double-spend.)
- **Capture**: DEBIT `USER_HELD`, CREDIT `MERCHANT` → status `CAPTURED`; emit settlement event.
- **Reverse/void** (before capture): DEBIT `USER_HELD`, CREDIT `USER_AVAILABLE` → status `REVERSED`.
- **Refund** (after capture): DEBIT `MERCHANT`, CREDIT `USER_AVAILABLE` → status `REFUNDED`.

**Invariants (assert these in tests):**
1. For every `transaction_id`: `sum(CREDIT) == sum(DEBIT)`.
2. `USER_AVAILABLE` balance never goes negative.
3. System-wide: `sum(all account balances) == 0` (closed double-entry system; `EXTERNAL_CLEARING` carries the offset).
4. A given `Idempotency-Key` produces at most one set of ledger entries.

**Money representation:** store amounts as `BIGINT` **minor units** (paise/cents). Never use float/double for money. Currency is ISO-4217 (`CHAR(3)`); reject cross-currency operations.

---

## 5. Data model

`accounts`
- `id` UUID PK
- `owner_ref` VARCHAR (nullable; groups a user's AVAILABLE+HELD)
- `kind` VARCHAR (USER_AVAILABLE | USER_HELD | MERCHANT | EXTERNAL_CLEARING)
- `currency` CHAR(3)
- `balance_minor` BIGINT NOT NULL DEFAULT 0
- `version` BIGINT NOT NULL DEFAULT 0  ← JPA `@Version` (optimistic lock)
- `status` VARCHAR (ACTIVE | FROZEN)
- `created_at`, `updated_at`

`transactions`
- `id` UUID PK
- `type` VARCHAR (FUND | AUTHORIZE | CAPTURE | REFUND | REVERSE)
- `status` VARCHAR (AUTHORIZED | CAPTURED | REVERSED | REFUNDED | SETTLED | PENDING_SETTLEMENT | FAILED)
- `payer_account_id`, `payee_account_id` UUID (FK)
- `amount_minor` BIGINT
- `currency` CHAR(3)
- `parent_transaction_id` UUID (nullable; capture/refund/reverse reference the authorize)
- `idempotency_key` VARCHAR (nullable, indexed)
- `created_at`, `updated_at`

`ledger_entries`
- `id` UUID PK
- `transaction_id` UUID FK
- `account_id` UUID FK
- `direction` VARCHAR (DEBIT | CREDIT)
- `amount_minor` BIGINT
- `created_at`
- Index on `account_id` (for balance/history queries)

`idempotency_keys`
- `key` VARCHAR PK
- `request_hash` VARCHAR (fingerprint of the request body)
- `state` VARCHAR (IN_PROGRESS | DONE)
- `response_status` INT
- `response_body` TEXT (JSON snapshot)
- `transaction_id` UUID (nullable)
- `created_at`

Use **Flyway** migrations (`src/main/resources/db/migration/V1__init.sql`, …).

---

## 6. API spec

Base path: `/api/v1`. All mutating money endpoints require an `Idempotency-Key` header.

| Method | Path | Purpose | Key request fields | Success |
|--------|------|---------|--------------------|---------|
| POST | `/accounts` | Create merchant or user (user creates AVAILABLE+HELD) | `ownerRef`, `kind`, `currency` | 201 |
| POST | `/accounts/{id}/fund` | Seed funds (test helper) | `amountMinor` | 200 |
| GET | `/accounts/{id}` | Balance + kind | — | 200 `{available, held}` for users |
| GET | `/accounts/{id}/ledger` | Ledger entries for account | — | 200 |
| POST | `/payments/authorize` | Place a hold | `payerAccountId`, `payeeAccountId`, `amountMinor`, `currency` | 201 `{transactionId, status:AUTHORIZED}` |
| POST | `/payments/{txnId}/capture` | Capture a hold | `amountMinor?` | 200 `{status:CAPTURED}` |
| POST | `/payments/{txnId}/refund` | Refund a capture | `amountMinor` | 200 `{status:REFUNDED}` |
| POST | `/payments/{txnId}/reverse` | Void an authorization | — | 200 `{status:REVERSED}` |
| GET | `/transactions/{id}` | Transaction detail | — | 200 |

**Idempotency semantics:**
- First request with a key → process, store response under the key, return it.
- Replay with same key + same `request_hash` → return the stored response (do **not** reprocess).
- Same key + **different** `request_hash` → `409 Conflict`.

**Error contract:** consistent JSON `{ "error": { "code", "message" } }`. Key codes: `INSUFFICIENT_FUNDS` (422), `ACCOUNT_NOT_FOUND` (404), `CURRENCY_MISMATCH` (422), `IDEMPOTENCY_CONFLICT` (409), `INVALID_STATE` (409, e.g. capturing a reversed txn).

---

## 7. Concurrency & correctness rules

- Balance mutation happens inside a single `@Transactional` service method that: loads the account, checks funds, writes ledger entries, updates `balance_minor`, saves (JPA bumps `@Version`).
- On `OptimisticLockException`, retry the whole operation up to N times (e.g. 3) with a tiny backoff; after that, fail with a retryable error.
- Test double-spend with a concurrency test: T threads each try to spend, total demand > balance → exactly the affordable subset succeeds, balance never negative, no lost updates.

---

## 8. Event-driven settlement (Full tier)

- Topic: `payledger.transactions`. On **capture**, publish `TransactionEvent { transactionId, type, amountMinor, currency, status, occurredAt }`.
- **Settlement consumer** (`group: settlement`) consumes captured events and calls `IssuerClient.settle(txn)` — a **stub** bean whose latency/failure rate is config-driven (to exercise retries and the breaker).
  - Success → mark transaction `SETTLED`.
  - Transient failure → throw; Spring Kafka `DefaultErrorHandler` retries with backoff.
  - After max attempts → route to dead-letter topic `payledger.transactions.DLT`.
- **Resilience4j** on `IssuerClient.settle`: `@CircuitBreaker` + `@Retry`; fallback marks the transaction `PENDING_SETTLEMENT` (safe to reprocess later). Breaker opens after a failure-rate threshold and short-circuits while open.

---

## 9. Observability

- Spring Boot **Actuator** + Micrometer + **Prometheus** registry.
- Endpoints: `/actuator/health`, `/actuator/prometheus`.
- Custom metrics: counters `payments.authorized|captured|refunded|reversed`, `settlement.success|failed|dlq`; a timer around `IssuerClient.settle`.
- Structured logs with `transactionId` and `idempotencyKey` in MDC.

---

## 10. Non-functional requirements

- **Correctness first:** invariants in Section 4 must hold under all tests.
- **Idempotent:** every mutating endpoint safe to retry.
- **Concurrency-safe:** no negative balances, no lost updates.
- **Observable:** health + metrics exposed.
- **Tested:** integration tests on real Postgres + Kafka via Testcontainers.
- **Reproducible:** `docker-compose up` brings the whole thing up; CI runs the suite.
- **(Stretch) Performance:** capture a real throughput/p99 for the authorize endpoint via k6 — that's the honest number for the resume.

---

## 11. Tech stack

- **Java 21**, **Spring Boot 3** (Web, Data JPA, Validation, Actuator).
- **PostgreSQL** + **Flyway** migrations.
- **Spring Kafka** + **Apache Kafka**.
- **Resilience4j** (spring-boot3 starter).
- **Redis** (Lettuce) — Stretch: in-flight idempotency lock (SETNX+TTL) and per-account velocity limit.
- **Micrometer + Prometheus**.
- **Testcontainers** (postgres, kafka), **JUnit 5**, **Mockito**, **AssertJ**, **Awaitility** (for async assertions).
- **Docker / docker-compose**, **GitHub Actions**.
- Build: Maven or Gradle (either is fine).

---

## 12. Suggested repo structure

```
payledger/
├─ src/main/java/com/hardik/payledger/
│  ├─ account/        (Account entity, repo, service, controller)
│  ├─ ledger/         (LedgerEntry, LedgerService — posts balanced entries)
│  ├─ transaction/    (Transaction entity, repo)
│  ├─ payment/        (Authorize/Capture/Refund/Reverse orchestration + controllers, DTOs)
│  ├─ idempotency/    (IdempotencyKey entity, IdempotencyService, filter/aspect)
│  ├─ settlement/     (Kafka producer, consumer, IssuerClient stub, Resilience4j config)
│  ├─ common/         (money utils, error handling @ControllerAdvice)
│  └─ config/         (Kafka, metrics, Redis)
├─ src/main/resources/
│  ├─ application.yml
│  └─ db/migration/V1__init.sql ...
├─ src/test/java/...  (unit + IT)
├─ docker-compose.yml (postgres, kafka, redis, prometheus[, grafana])
├─ .github/workflows/ci.yml
├─ load/authorize.js  (k6 script — stretch)
└─ README.md          (architecture diagram, run steps, demo curl script)
```

---

## 13. Milestones & task-wise checklist

### Day 1 — Foundation + double-entry ledger (Core)
- [ ] Init Spring Boot 3 / Java 21 project (Web, Data JPA, Validation, Actuator, Flyway, Postgres driver).
- [ ] `docker-compose.yml` with Postgres; app connects; `/actuator/health` green.
- [ ] Flyway `V1__init.sql`: `accounts`, `transactions`, `ledger_entries`, `idempotency_keys`.
- [ ] Entities + repositories; `@Version` on `Account`.
- [ ] `LedgerService.post(transaction, List<Leg>)` — writes balanced entries + updates balances in one `@Transactional`; rejects unbalanced legs.
- [ ] Account endpoints: create, fund (test helper), get balance, list ledger.
- [ ] Unit test: ledger invariant (legs must sum to zero); money minor-unit math.
- **End of day:** can create/fund accounts and see balances move via balanced ledger entries.

### Day 2 — Payment lifecycle + idempotency + concurrency (Core)
- [ ] `POST /payments/authorize` (hold: DEBIT available, CREDIT held) with fund check.
- [ ] `capture`, `refund`, `reverse` with state-machine validation (`INVALID_STATE` on bad transitions).
- [ ] Idempotency: `Idempotency-Key` handling (store request hash + response; replay returns stored; conflict → 409). Apply to all four mutating endpoints.
- [ ] Optimistic-lock retry wrapper on balance mutations.
- [ ] `@ControllerAdvice` error contract + validation.
- [ ] Unit tests: idempotency service, state machine, insufficient-funds path.
- **End of day:** full authorize→capture→refund/reverse flow, retry-safe.

### Day 3 — Event-driven settlement + resilience + metrics (Full)
- [ ] Add Kafka to compose; `KafkaTemplate` producer; publish `TransactionEvent` on capture.
- [ ] Settlement consumer + `IssuerClient` stub (config-driven latency/failure).
- [ ] Retry + dead-letter topic via `DefaultErrorHandler` / `DeadLetterPublishingRecoverer`.
- [ ] Resilience4j `@CircuitBreaker` + `@Retry` on `IssuerClient.settle`; fallback → `PENDING_SETTLEMENT`.
- [ ] Actuator + Prometheus registry; custom counters/timer; MDC logging.
- **End of day:** captures settle asynchronously; failures retry then dead-letter; breaker trips under sustained issuer failure.

### Day 4 — Tests, CI, docs, (stretch perf) (Full + Stretch)
- [ ] Testcontainers IT harness (Postgres + Kafka).
- [ ] Integration tests for the scenarios in Section 14.
- [ ] `.github/workflows/ci.yml`: JDK 21, build + test on push/PR (runner has Docker for Testcontainers), build image.
- [ ] `README.md`: architecture diagram, run steps, demo `curl` script hitting the full flow.
- [ ] **Stretch:** Redis in-flight idempotency lock (SETNX+TTL) + per-account velocity limit.
- [ ] **Stretch:** k6 load test on `/payments/authorize`; record throughput + p99 → add to resume bullet.
- **End of day:** green CI, reproducible demo, real numbers (if stretch done).

---

## 14. Testing plan

**Unit**
- Ledger legs must balance; unbalanced posting rejected.
- Money math in minor units; currency-mismatch rejected.
- Idempotency: same key+body replays; same key+different body conflicts.
- State machine: illegal transitions rejected.

**Integration (Testcontainers: Postgres + Kafka)**
1. Authorize → capture: balances correct, `sum(legs)=0`, system sum = 0.
2. Duplicate `Idempotency-Key` on authorize: one transaction, balance changes once.
3. **Concurrency:** N parallel authorizes exceeding balance → no overdraw, no lost update.
4. Refund after capture restores available balance.
5. Reverse before capture releases the hold.
6. Capture publishes an event; consumer marks `SETTLED`.
7. Issuer fails past max retries → event lands in `payledger.transactions.DLT`.
8. Sustained issuer failures open the circuit breaker → fallback path (`PENDING_SETTLEMENT`).

Use **Awaitility** for the async settlement assertions.

---

## 15. Definition of Done — mapped to resume claims

Only claim a bullet once its row is checked:

| Resume claim | Done when |
|--------------|-----------|
| "double-entry ledger supporting authorize/capture/refund/reversal" | All four flows post balanced entries; invariants hold in tests |
| "idempotency keys … guarantee exactly-once posting" | Duplicate-key test proves single posting |
| "optimistic locking … prevent double-spend under concurrent requests" | Concurrency test proves no overdraw/lost update |
| "event-driven Kafka workflows with retry / DLQ topics" | Capture→event→settle works; failures dead-letter |
| "Resilience4j circuit breaker over a stubbed issuer" | Breaker opens under failure; fallback path tested |
| "verified … with JUnit + Testcontainers" | Integration suite green against real Postgres+Kafka |
| "Actuator / Prometheus metrics" (plain text on resume) | `/actuator/prometheus` exposes custom metrics |
| "GitHub Actions CI" (plain text on resume) | CI runs build+tests on push/PR |

If a row can't be checked before HR submits, edit that phrase out of the resume bullet.

---

## 16. Demo script (for the README and interviews)

1. `docker-compose up -d` (postgres, kafka, redis, prometheus).
2. Create a merchant + a user; fund the user.
3. Authorize a payment → show `held` up, `available` down.
4. Replay the same authorize with the same `Idempotency-Key` → identical response, balance unchanged.
5. Capture → show event flowing to the settlement consumer → status `SETTLED`.
6. Fire concurrent authorizes over the balance → show none overdraw.
7. Flip the issuer stub to "always fail" → watch retries, then the message in the DLT, then the breaker open.
8. Open `/actuator/prometheus` (and Grafana if built) to show the metrics moving.

---

## 17. Risks & descope guide

- **Auth/capture/hold split feels heavy?** Fall back to a single `PAYMENT` (DEBIT payer available, CREDIT merchant) + `REFUND`. Still double-entry, still idempotent, still concurrency-safe — just drop the hold semantics, and trim "authorize/capture/reversal" to "payment/refund" on the resume.
- **Kafka eating time?** Ship Core (Section 3) and defer settlement; trim resume bullet 2 to the tested pieces.
- **Testcontainers + CI flaky?** Pin image versions; give Kafka enough startup time (Awaitility, not `Thread.sleep`).
- **Don't gold-plate:** no extra endpoints, no multi-currency, no auth server. Correctness + reliability + tests are the whole point.
