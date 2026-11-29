# PayLedger — Decision Log

Every design choice made while building PayLedger, so they can be reviewed in one place.
Newest work first within each section. Status legend:

- **Open**: needs your call. Each has a recommendation.
- **Made**: decided and built; listed so you can veto it.
- **Inherited**: already in the code before this log started.

Last updated: 2026-11-28 (Day 4 done; web console built).

---

## 1. Open: needs your call

| # | Question | Options | Recommendation |
|---|----------|---------|----------------|
| O1 | **Nothing re-settles `PENDING_SETTLEMENT` payments.** When the breaker is open, payments are parked there and stay there forever. | (a) Scheduled sweeper re-enqueues an outbox event for pending payments every N seconds. (b) Manual "retry settlement" endpoint. (c) Leave it; it's a demo. | **(a)**. About 40 lines, reuses the outbox, and completes the PRD's "safe to reprocess later" story. Needs a backoff so a long outage doesn't spam. |
| O2 | **Demo endpoints are always on.** `/api/v1/demo/issuer` (change failure rate, reset breaker) has no auth and runs in every environment. | (a) Only enable under a `demo` Spring profile. (b) Keep as is. | **(a)** before any deploy. Fine locally. |
| O3 | **Idempotency keys never expire.** The `idempotency_keys` table grows forever. | (a) Delete DONE keys older than 24h on a schedule (Stripe's window). (b) Keep forever. | **(a)**, alongside the Stretch Redis work. |
| O4 | **A key can get stuck `IN_PROGRESS`** if the app crashes between claiming a key and finishing the request. Every retry then gets 409 `IDEMPOTENCY_IN_PROGRESS`. | (a) Redis in-flight lock with TTL (PRD Stretch). (b) Treat IN_PROGRESS rows older than ~60s as abandoned and let the next request take over. | **(b)** is ~15 lines and closes the gap without Redis; **(a)** if you do the Stretch tier anyway. |
| O5 | **Partial refunds are single-shot.** One refund per payment; a partial refund still moves the payment to `REFUNDED`, so the rest can never be refunded. | (a) Allow several refunds up to the captured total, add `PARTIALLY_REFUNDED` (needs a migration). (b) Keep. | Keep for now (PRD doesn't ask for it). Do (a) if the frontend needs it. |
| O6 | **Settlement moves no money.** It only changes the payment's status to `SETTLED`. | (a) Add a `MERCHANT_SETTLED`/payout account and post DEBIT merchant, CREDIT payout on settlement. (b) Keep status-only (PRD wording). | Keep for the PRD scope; (a) makes a good interview extension. |
| O7 | **First fund in a currency can create two clearing accounts** if two funds race (no unique constraint on `EXTERNAL_CLEARING` per currency). Books still balance. | (a) Partial unique index on `(kind, currency) WHERE kind='EXTERNAL_CLEARING'` + seed it in a migration. (b) Ignore. | **(a)**, small migration. |
| O8 | **Refund racing settlement.** If a refund commits while the issuer call is in flight, the issuer has settled money that was refunded. We keep the payment `REFUNDED` and log a warning. | (a) Reconciliation job / reversal call to the issuer. (b) Block refunds while a settlement is in flight. (c) Accept for the demo. | (c) for now; mention it as a known limit. |
| ~~O9~~ | ~~Git.~~ **Resolved (Day 4):** repo set up, history joined with GitHub's initial commit, `bin/` untracked. See D4.13. | — | — |
| O10 | **CI has never actually run.** The workflow is written and everything it runs passes locally, but nothing has been pushed. | (a) Push `main` + `day-4`, open a PR, watch the first run. (b) Wait. | **(a)** when you're ready; it needs your OK since it publishes to GitHub. |
| O11 | **Stretch tier not started:** Redis in-flight idempotency lock + per-account velocity limit; k6 load test for a real p99/throughput number. | (a) Do k6 first (gives the resume number; needs `brew install k6`). (b) Redis lock (also fixes O4). (c) Skip. | **(a)** then **(b)**. |
| O13 | **Typography and colour were picked by me, not you.** You chose the direction (C. Modern fintech) and "Loud"; the design process normally asks you to pick type, then palette. I chose Bricolage Grotesque (display; condensed heavy figures) + Schibsted Grotesk (interface), and cobalt `#2B3BFF` as the one accent. | (a) Keep. (b) Tell me what to change; the tokens live in one file (`frontend/src/styles/tokens.css`) and `.claude/design.md`. | Review the prototype and say what feels off. |
| O14 | **How the console is served outside dev.** Today: `npm run dev` (Vite, proxies `/api` to :8081). Nothing serves the built console in Docker or production. | (a) Serve `frontend/dist` as Spring Boot static resources (one container, same origin, no CORS). (b) nginx container in compose that proxies `/api`. | **(a)** if you deploy it; it's the smallest moving part. |
| O15 | **The lab detects a dead-letter by a counter, not per payment.** "Test capture" compares `payledger_settlement_total{result="dlq"}` before and after; another failing settlement at the same moment could be misattributed. | (a) Endpoint exposing a payment's settlement attempts. (b) Keep (fine for a single-user demo). | (b) for now. |
| O12 | **Image is 627 MB** (Ubuntu-based Temurin JRE). | (a) `eclipse-temurin:21-jre-alpine` or distroless (~200 MB). (b) jlink a custom runtime. (c) Keep. | (c) for now; (a) is a one-line change if size matters. |

---

## 2. Web console (`frontend/`)

| # | Decision | Why | Alternatives considered |
|---|----------|-----|------------------------|
| F.1 | **No Figma; designed and built in code.** | Your only Figma access is the Upgrad org with a View seat (can't create files, and it's a work account for a personal project). You picked "Skip Figma". | A personal Figma file shared with your work login; trying the org's drafts. |
| F.2 | **Direction C (modern fintech), loud** (your picks). Loudness spent in three places: the **ledger equation** hero (money in + available + held + merchants **= ₹0.00** on a cobalt slab), the **flow rail** (debit account → cobalt rail carrying the amount → credit account) on every posting, and huge condensed figures. Everything else is quiet: flat panels with 1 px lines, one accent, status colours only in badges. | The hero shows the one thing a double-entry ledger promises, live from `/stats`; it replaces generic KPI tiles. Recorded as signature traits in `.claude/design.md`. | KPI tile row; dark ops console (direction A); ledger-book serif (B). |
| F.3 | **Stack:** React 19, Vite 7, TypeScript 5.9, React Router 7, TanStack Query 5, plain CSS with tokens; fonts self-hosted via Fontsource. **Pinned to majors I know**, though newer ones exist (Vite 8, Router 8, TS 7). | Avoids guessing at changed APIs; upgrade later deliberately. | Latest majors; Tailwind; a component kit. |
| F.4 | **One `PayLedgerApi` interface, two implementations:** live (`fetch`; Vite dev server proxies `/api` and `/actuator` to :8081, so no CORS config) and an **in-browser mock** that follows the backend's rules (balanced postings, no overdraft, state machine, idempotency replay/conflict, 3 × 3 settlement attempts, breaker opening at ≥ 50% failures after 10 calls). Mock rules are unit-tested (10 tests) so the prototype can't show a guarantee the backend lacks. | The published prototype has to work without a backend. | CORS on the backend + always-live; MSW. |
| F.5 | **Backend read endpoints added** for the console: `GET /api/v1/payments` (newest first, captured/refunded amounts), `GET /api/v1/payments/{id}` (each posting with its legs), `GET /api/v1/accounts` (users as available + held pairs), `GET /api/v1/stats` (counts by status, volumes, balance by account kind, unbalanced-transaction count). 6 new integration tests. | The API had no way to list anything. | Client-side bookkeeping of ids. |
| F.6 | Lists order by `created_at DESC, id DESC`. | `created_at` is whole seconds (D1.1); the id tie-break keeps the order **stable** across polls (rows don't jump), though not true insertion order within a second. | A sequence column (migration). |
| F.7 | **Polling, not push:** stats and payments 3 s, a settling payment 1 s (stops on any final state), issuer 2 s, accounts 5 s; one **Live updates** switch pauses all of it. | Simple and enough for a demo. The pause switch satisfies the "anything that updates by itself can be paused" rule. | SSE/WebSocket from the backend. |
| F.8 | **No optimistic updates;** every money move refetches from the server. | The screen never shows a state the backend rejected. | Optimistic UI with rollback. |
| F.9 | **Every money action carries a visible, client-generated idempotency key** (new key after each success). The New payment sheet has **Send again with same key**, which shows the API's `Idempotent-Replayed: true`. | Makes the idempotency guarantee demonstrable, not just claimed. | Hidden keys. |
| F.10 | Refund and Reverse confirm in a modal stating the amount and recipient (Cancel is the default); Capture doesn't. Partial amounts are one choice away (Full / Partial). | They move money and can't be undone; capture is the expected next step. | Confirm everything; type-to-confirm. |
| F.11 | **Routing:** hash routes (`#/payments/<id>`) locally and live; the published prototype uses in-memory routing. | The artifact frame only passes a plain `#name` between its URL and the page. | Browser history routing (needs server rewrites). |
| F.12 | The lab's **race** creates a fresh funded user each run; **test capture** creates a fresh ₹10 user. Accounts accumulate; nothing cleans up. | Each run starts from a known balance. | Reuse one user and top it up. |
| F.13 | The lab explains that **dead-letter vs. Pending settlement depends on the breaker's recent calls** (D3.12) and tells you to reset the breaker to see a dead-letter first. | Found while testing: with earlier successes in the window, the breaker opened after 6 failures and the first failing payment was parked, not dead-lettered. | Silently auto-reset the breaker (would hide real behaviour). |
| F.14 | **Responsive:** the rail becomes a top bar + menu sheet below 900 px; tables become label/value rows below 640 px; detail stacks progress → next step → postings; the flow rail turns vertical. Checked at 375 px: no route overflows. | Order of need on small screens. | Separate mobile layouts. |
| F.15 | CI gets a **frontend job** (npm ci, tests, type-check, live and prototype builds). | Keeps the console from rotting. | — |
| F.16 | **Independent design check, round 1: FIX-FIRST** (measured at 1440 / 1280 / 375). Fixed: equation figures overflowing at 1440 and overlapping at 1280; Recent payments hiding Amount at 1280; five slots changing size as data arrived; test capture polling while Live updates was paused; four brief items missing (out-of-balance count, Refunded column, breaker visible on phones, selected user's balance); 32 px copy buttons and segmented options; off-token colours and off-scale spacing. Round 2 re-checks before merge. | The check exists to catch what the builder's own screenshots miss; it did. | Ship and fix later. |
| F.17 | **After a refusal the server stored (4xx), the console generates a new idempotency key**; after a network error, 5xx, a lost race or "still in progress" it keeps the key. | The backend replays a stored refusal for that key forever, so a corrected request needs a new key; but a timed-out request may have succeeded, so retrying it must reuse the key. Found by the design check: lowering the amount after "not enough balance" failed with a key conflict. | Always new key (unsafe on timeouts); never rotate (the bug). |
| F.18 | Known limits kept: the stepper drops "Settled" after a refund (no settlement history is stored), and loading skeletons don't match the 375 px card layout. | Fixing the first needs a backend field; the second is cosmetic. | — |

---

## 3. Day 4: integration tests, CI, Docker, docs

| # | Decision | Why | Alternatives considered |
|---|----------|-----|------------------------|
| D4.1 | **Testcontainers 1.21.4** (overriding Boot 3.3's 1.19.8) with the official **`apache/kafka:3.8.1`** container, same image as compose. | 1.19.8 only supports Confluent Kafka images and an older Docker API that newer Docker Engines reject. Using one Kafka image everywhere avoids "works in compose, not in tests". | `confluentinc/cp-kafka` with 1.19.8 (another ~800 MB image, differs from compose); Testcontainers 2.x (renamed artifacts). |
| D4.2 | **Two test tasks:** `test` = unit tests (no Docker); `integrationTest` = classes tagged `integration`. `check`/`build` run both. | Keeps the everyday loop fast and Docker-free; CI still runs everything. | One task (every `./gradlew test` needs Docker); separate source set (more Gradle config). |
| D4.3 | Integration tests run the **whole app on a random port over HTTP** (`TestRestTemplate`), against **one Postgres + one Kafka container shared by all test classes**. | Tests the real wiring: HTTP, validation, idempotency headers, transactions, Kafka. Shared containers keep the suite at ~8s. | MockMvc + embedded Kafka (doesn't test the real broker). |
| D4.4 | ITs shorten **timings** (no issuer latency, 10 ms retry waits, 100 ms Kafka backoff, 100 ms outbox poll) but keep the **production retry and breaker counts**. ITs set **10 optimistic-lock attempts** (production: 5). | Fast and still tests the real DLT-before-breaker arithmetic. With 10 attempts every racing request ends in success or `INSUFFICIENT_FUNDS`, so the concurrency test can assert *exactly* 10 successes instead of "at most 10". | Production timings (slow); production attempts (flaky exact count). |
| D4.5 | **Ledger invariants checked after every integration test** across the whole database (each transaction sums to zero, all balances sum to zero, no overdrawn user). | Catches any test, or bug, that leaves the books inconsistent. | Check only in dedicated tests. |
| D4.6 | Settlement ITs **wait for the consumer to be idle** (outbox empty + consumer-group lag 0) before and after each test. | Otherwise one test's in-flight settlement can hit the issuer after the next test made it fail, skewing the breaker. | Separate app context per test (slow); fixed sleeps (flaky). |
| D4.7 | **Mutation-checked** the key test: with `@Version` removed from `Account`, the 30-way concurrency test fails (all 30 authorizations succeed on a balance for 10). Restored afterwards. | Proves the test actually detects double-spend, rather than passing by luck. | — |
| D4.8 | **CI**: one job on pushes to `main` and on pull requests: JDK 21 → `./gradlew build` (unit + Testcontainers ITs, using the runner's Docker) → upload test reports on failure → `docker build`. The image is **built, not pushed**. | Matches the PRD; no registry or secrets needed yet. | Run on every branch push (duplicate runs for PR branches); push the image to GHCR (needs a decision on registry/tags). |
| D4.9 | **Dockerfile**: multi-stage (Temurin 21 JDK builds with the Gradle wrapper → Temurin 21 JRE runs), **non-root user**, BuildKit cache for Gradle; tests are not run in the image build (CI already ran them). Base tags `21-jdk`/`21-jre` float on patch releases. | Small attack surface, picks up JDK security patches. | Buildpacks (`bootBuildImage`, slower, pulls large builders); pinned digests (reproducible but must be bumped by hand). See O12 for size. |
| D4.10 | Compose **`app` service behind the `app` profile**: `docker compose up` = Postgres + Kafka for local dev; `docker compose --profile app up --build` = everything in Docker. | The PRD wants one command to bring everything up, but the app normally runs from Gradle/IDE during development; always starting the container would clash on port 8081. | App always in compose. |
| D4.11 | **Health:** the issuer breaker is registered in `/actuator/health` but **can't mark the app DOWN** (`allow-health-indicator-to-fail: false`). Verified: with the breaker OPEN, health is `UP` with breaker state `OPEN` in the details. | An issuer outage is not the app's fault; a DOWN app would get restarted by an orchestrator for nothing. | Let it fail health (restarts on every issuer outage). |
| D4.12 | **`scripts/demo.sh`** (bash + curl + jq) walks the PRD demo end to end and restores the issuer when done. README written for GitHub visitors: guarantees table (each claim tied to its test), architecture + lifecycle diagrams (Mermaid), run/test instructions, limitations. | Demo is re-runnable and verified against both the Gradle-run app and the Docker image. | Postman collection. |
| D4.13 | **Git:** your local repo had an unfinished merge of GitHub's README-only commit (unrelated histories). Committing Day 3 completed it, so `main` now contains `origin/main` and will push as a fast-forward. `bin/` (VS Code build output) is ignored and untracked. Day 4 is on branch `day-4`, uncommitted. **Nothing pushed.** | Fixes the unpushable history without discarding anything. | Force-push over GitHub's commit; rebase (can't replay the merge). |

---

## 4. Day 3: event-driven settlement, resilience, metrics

| # | Decision | Why | Alternatives considered |
|---|----------|-----|------------------------|
| D3.1 | **Transactional outbox** for the capture event (`outbox_events`, V3). The capture and its event commit in one DB transaction; `OutboxRelay` polls every 500 ms and publishes. | Direct publish either loses the event (publish after commit, crash in between) or sends an event for a capture that rolled back (publish before commit). Verified: with Kafka stopped, capture still succeeded (0.05s); during a 25s outage the event waited in the outbox and the payment settled once Kafka returned. | Publish in `@TransactionalEventListener(AFTER_COMMIT)`: simpler, but loses events on crash. |
| D3.2 | Outbox publishes **in id order and stops at the first failed send**; rows locked with `FOR UPDATE SKIP LOCKED`; published rows kept with `published_at`. | Keeps each payment's events in order; several app instances can relay safely. Rows kept for audit (no cleanup job yet). | Delete after publish; publish all and skip failures (breaks ordering). |
| D3.3 | Delivery is **at-least-once**; the consumer is idempotent (skips payments already `SETTLED`/`REFUNDED`) and the issuer contract says settle must be idempotent per payment. | Exactly-once across DB + Kafka needs Kafka transactions plus a DB/Kafka 2PC story; not worth it here. | Kafka transactions / exactly-once semantics. |
| D3.4 | **Events are plain JSON strings** (String serializer both ways), written and read with Jackson by our code. | Avoids JsonSerializer type headers and trusted-package setup; dead-lettered messages keep the exact original bytes; a bad payload is just a parse error we classify ourselves. | Spring Kafka `JsonSerializer`/`JsonDeserializer` + `ErrorHandlingDeserializer`. |
| D3.5 | Event = PRD fields **plus `eventId`**. `transactionId` is the **payment id** (AUTHORIZE txn); `amountMinor` is the **captured** amount; Kafka key = payment id. Only CAPTURE events are published. | Settlement acts on the payment; key = payment id keeps a payment's events on one partition. | Key by capture-child id; publish refund/reverse events too (no consumer for them yet). |
| D3.6 | Settlement updates the **payment's status**: `CAPTURED → SETTLED`, or `CAPTURED → PENDING_SETTLEMENT` while the breaker is open; `PENDING_SETTLEMENT → SETTLED` on a later success. | Matches the PRD; the state machine already allowed these moves. | Status on the CAPTURE child transaction. |
| D3.7 | The **issuer call runs outside any DB transaction**; status is written afterwards in a short transaction via `OptimisticRetry`. | A slow issuer must not hold a DB connection or row lock. | One transaction around everything (simpler, but locks during the remote call). |
| D3.8 | **Resilience4j set up in code** (`Retry(CircuitBreaker(issuer))` decorators in `IssuerGateway`), configured from `application.yml`, **not `@CircuitBreaker`/`@Retry` annotations**. | Unit tests exercise the real breaker and retry without Spring AOP; wrapping order is explicit; no `spring-boot-starter-aop`. Same library, same config, same actuator/metrics. | Annotations (what the PRD wording says). Easy to switch if you prefer the annotation look for the resume. |
| D3.9 | Resilience wraps a separate **`IssuerGateway`**, not the stub. Fallback only for **breaker open** (`CallNotPermittedException` → `DEFERRED` → `PENDING_SETTLEMENT`). Other failures are rethrown. | If the fallback caught everything, nothing would ever reach the dead-letter topic. This split gives both behaviours the PRD wants. | Fallback on every failure (no DLT); resilience annotations on the stub itself. |
| D3.10 | **Layered retries:** Resilience4j 3 attempts (100 ms apart) × Kafka 3 deliveries (500 ms apart) = **9 issuer calls before the DLT**. | In-process retries handle blips cheaply; Kafka redelivery handles longer ones. Verified: exactly 3 delivery attempts logged, then dead-lettered. | Only one layer of retries. |
| D3.11 | **Breaker:** count window 20, **minimum 10 calls**, opens at 50% failures, stays open 30s, 3 trial calls when half-open. | Minimum 10 > the 9 calls one failing event makes, so from a fresh breaker the first failing event reaches the DLT and the next one opens the breaker. That's the PRD demo order. | Smaller window (breaker opens before anything is dead-lettered). |
| D3.12 | ⚠ **Consequence of D3.10–11:** whether a failing event is dead-lettered or parked as PENDING depends on the breaker's recent history. In a long outage most events become PENDING, not DLT. | Expected circuit-breaker behaviour, but worth knowing; it's why O1 matters. The demo uses `POST /api/v1/demo/issuer/breaker/reset` to start from a known state. | — |
| D3.13 | **Blocking retries** (`DefaultErrorHandler` + `FixedBackOff`): a failing record holds up its partition for ~1s while it retries. | Simple, ordered, enough at demo volume. | Non-blocking `@RetryableTopic` (retry topics); better throughput, more topics and moving parts. |
| D3.14 | **Not retried, straight to DLT:** `MalformedEventException` (unparseable / missing fields) and `PayLedgerException` (e.g. unknown payment). | Retrying can't fix them. Verified: a garbage message failed once and was dead-lettered in the same millisecond. | Retry everything. |
| D3.15 | DLT name `payledger.transactions.DLT` (Spring's default suffix, matches the PRD). Both topics have **3 partitions**, created by the app. | DLT records go to the same partition number as the source, so the DLT needs at least as many. | — |
| D3.16 | Every failed delivery attempt and every dead-letter is **logged with its root cause and payment id**. | Spring Kafka logs neither by default; the first version logged only "listener threw exception". | — |
| D3.17 | **Stub issuer** latency/failure rate from config, **changeable at runtime** via `PUT /api/v1/demo/issuer`; breaker resettable via `POST /api/v1/demo/issuer/breaker/reset`. | Makes PRD demo step 7 ("flip the issuer to always fail") possible without restarts, and repeatable. See O2. | Env vars + restart. |
| D3.18 | **Metrics are dimensional:** `payledger_payments_total{status}`, `payledger_settlement_total{result=settled\|deferred\|skipped\|failed\|dlq}`, timer `payledger_issuer_settle_seconds{outcome}`, plus Resilience4j's own breaker metrics. Payment counters are incremented **after commit**. | One metric per concept with tags is the Prometheus/Grafana norm; after-commit means retried attempts and idempotent replays never inflate counts. | PRD's literal names (`payments.authorized`, `settlement.success`, …) as separate metrics. |
| D3.19 | **Logs carry `txn=` and `key=`** (payment id, Idempotency-Key) via MDC: set by a request interceptor, by authorize once the payment exists, and by the Kafka listener. | PRD requirement; lets you grep one payment's whole story. | Structured JSON logging (not needed yet). |
| D3.20 | Kafka is **`apache/kafka:3.8.1`** (pinned, KRaft, no ZooKeeper) on host port **9094**. No Prometheus/Grafana/Redis containers yet. | 9092/9093 are taken by a Kafka already on your machine. Prometheus/Grafana/Redis are Stretch. | `confluentinc/cp-kafka:latest` (already local, but unpinned). |
| D3.21 | Producer: `acks=all`, idempotence on, `max.block.ms=5000`, `delivery.timeout.ms=10000`. Consumer: group `settlement`, `auto-offset-reset=earliest`, one consumer thread for 3 partitions. | Fail fast when Kafka is down (the outbox retries); no event skipped on first start. | Defaults (60s blocking when Kafka is down). |
| D3.22 | **Kafka integration tests deferred to Day 4** (Testcontainers, per the PRD). Day 3 is covered by unit tests plus end-to-end runs against the compose stack. | Keeps Day 3's suite fast and Docker-free. | Embedded Kafka tests now. |

---

## 5. Day 2: payments, idempotency, concurrency

| # | Decision | Why | Alternatives considered |
|---|----------|-----|------------------------|
| D2.1 | A **payment is its AUTHORIZE transaction**; its status is the payment status. Capture/refund/reverse are **child transactions** (`parent_transaction_id`). On children, payer/payee = account **debited/credited**. | One id for the client to hold; each child's amount matches its ledger legs. | One row updated through the lifecycle (loses history). |
| D2.2 | **Partial capture releases the remainder** back to available, posted as a separate REVERSE child. | Leaving the remainder in `held` would strand money. | Reject partial capture; one 3-leg posting. |
| D2.3 | **Refund allowed after capture, including after settlement** (`CAPTURED`, `SETTLED`, `PENDING_SETTLEMENT`). Reverse only before capture. | Matches card semantics: void before capture, refund after. | Block refunds until settled. |
| D2.4 | **Optimistic locking on transactions too** (`version` column, V2), not just accounts. | Concurrent capture vs reverse on the same payment can't both commit; the loser re-reads and gets `INVALID_STATE`. | Pessimistic `SELECT … FOR UPDATE` on the payment. |
| D2.5 | **`OptimisticRetry`**: hand-written, each attempt in a fresh transaction, **5 attempts**, linear backoff 20 ms + jitter; then 409 `CONCURRENT_MODIFICATION`. It must own the transaction, so payment methods are `@Transactional(MANDATORY)`. | PRD said "e.g. 3"; with 30 parallel requests on one account, 3 wasn't enough for "exactly the affordable subset succeeds". Verified: 30 parallel ₹10 authorizations on ₹100 → exactly 10 succeed, 52 conflicts retried, 0 give-ups. | spring-retry `@Retryable` (extra dependency, retry boundary less explicit). |
| D2.6 | `fund` also goes through `OptimisticRetry`. | Every fund touches the shared clearing account, so concurrent funds collide there. | — |
| D2.7 | **Idempotency stored in Postgres.** Claim with `INSERT … ON CONFLICT DO NOTHING` (own transaction); the **ledger posting and the DONE record commit in the same transaction**. | Atomic: money moves and the stored response exist together, or neither does. Verified: 10 parallel requests with one key → exactly 1 transaction. | Redis lock (Stretch); store response after commit (gap on crash). |
| D2.8 | Fingerprint = SHA-256 of **operation name + JSON of (path id, body)**. | Same key reused on another endpoint or payment is a conflict, not a replay. | Hash of the raw body only. |
| D2.9 | **Business errors are stored and replayed** (e.g. `INSUFFICIENT_FUNDS` stays the answer for that key). **Retryable errors free the key** (`CONCURRENT_MODIFICATION`, any 5xx, unexpected exceptions). | Stripe's model: a key's answer never changes; transient failures can be retried with the same key. | Store only successes. |
| D2.10 | Duplicate request while the first is still running → 409 **`IDEMPOTENCY_IN_PROGRESS`** (new code). Replays carry header **`Idempotent-Replayed: true`** (not on replayed errors). | Client can tell "retry shortly" from "you reused a key". | Block until the first finishes. |
| D2.11 | Idempotency on the **four payment endpoints only**; `fund` (test helper) has none. | PRD Day 2 lists four endpoints. | Require it on fund too. |
| D2.12 | Keys up to **128 chars**; blank → 400. | Column is `VARCHAR(128)`. | — |
| D2.13 | **Error handling** extends Spring's `ResponseEntityExceptionHandler`. New codes: `NOT_FOUND`, `METHOD_NOT_ALLOWED`, `UNSUPPORTED_MEDIA_TYPE`, `CONCURRENT_MODIFICATION`, `IDEMPOTENCY_IN_PROGRESS`. Version conflicts that escape a retry → 409, not 500. | The old catch-all turned unknown URLs, malformed JSON, bad UUIDs and wrong methods into 500s. | Handle each Spring exception by hand. |
| D2.14 | **Swagger** via springdoc 2.6.0 (matches Boot 3.3), only `/api/**`, groups Payments / Accounts / Transactions / Demo controls, Petstore fallback disabled. | You asked for Swagger; groups/titles because "account-controller" with no titles hid the create-account API. | — |
| D2.15 | **Ports:** Postgres host **5434** (5432 local Postgres, 5433 another project's container), app **8081** (8080 taken). Overridable via `PAYLEDGER_DB_PORT` / `DB_URL`. | Avoids clashes on this machine. | — |

---

## 6. Day 1 (inherited)

| # | Decision | Note |
|---|----------|------|
| D1.1 | Timestamps are **`BIGINT` epoch seconds**, not `TIMESTAMPTZ`. | One-second resolution; ordering within a second is arbitrary (the outbox uses its own sequence for that reason). |
| D1.2 | Entity named **`TransactionRecord`** (table `transactions`). | Avoids clashing with Spring's `@Transactional` imports. |
| D1.3 | Creating `USER_AVAILABLE` or `USER_HELD` creates the **pair**. | A user can't exist half-split. |
| D1.4 | `EXTERNAL_CLEARING` is the only account allowed to go negative; auto-created per currency on the first fund. | See O7 for the race. |
| D1.5 | `LedgerService.post` merges legs per account before applying them. | Prevents a second load of the same account from overwriting the first delta. |

---

## 7. How it was verified

### Day 4

- `./gradlew clean build` (what CI runs): **120 unit + 10 integration tests pass**, ~30s.
- Integration suite: 5 full runs, 0 failures; mutation check described in D4.7.
- Docker image built locally; `docker compose --profile app up --build` started the full stack and `scripts/demo.sh` passed against the containerized app.
- `/actuator/health` checked with the breaker OPEN: app `UP`, breaker `OPEN` in the details.

### Day 3

- **Unit tests:** 120, all passing (`./gradlew test`). New in Day 3: outbox relay, issuer stub, issuer gateway (real Resilience4j breaker/retry), settlement service, listener, logging context, demo controls, payment events and metrics.
- **End-to-end against the compose stack** (scripts kept outside the repo):
  - capture → outbox → Kafka → issuer → `SETTLED`; outbox row marked published; log lines carry `txn=`.
  - issuer at 100% failure → 3 delivery attempts → dead-letter topic with the original event and `IssuerUnavailableException` header; payment stays `CAPTURED`; breaker still CLOSED after 9 calls.
  - next payment → breaker OPEN → `PENDING_SETTLEMENT`; further payments deferred **without calling the issuer**; `/actuator/circuitbreakers` and Prometheus show OPEN.
  - malformed message → 1 attempt → dead-letter topic.
  - Kafka stopped → capture still succeeds (0.05s in the short-outage run).
  - Kafka stopped 25s (longer than the 10s producer timeout) → event waits unpublished, relay logs and retries, payment settles after Kafka returns.
  - ledger invariants hold across the whole database (every transaction sums to zero; all balances sum to zero).
