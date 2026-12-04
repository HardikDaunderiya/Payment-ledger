# Deploying PayLedger on free tiers

The console runs on Vercel, the API on Render, Postgres on Neon and Kafka on Aiven. All four
have free plans that need no credit card.

```
browser ──> Vercel: the console (static React build)
              │  /api/* and /actuator/prometheus are forwarded (frontend/vercel.json)
              ▼
            Render: the API, a GraalVM native binary (free plan: 0.1 CPU, 512 MB)
              ├──> Neon: Postgres
              └──> Aiven: Kafka (payledger.transactions and its .DLT)

GitHub Actions, on every green build of main:
  compile the native image ─> smoke-test it ─> push to ghcr.io ─> call Render's deploy hook
  ─> wait until the live API reports the new commit (calling the hook again if Render times out)
```

The API is a native image because Render's free plan gives it a tenth of a CPU. In a local test
under that limit, the regular JVM image had still not finished starting after 13 minutes; the
native image started in 30 seconds using 116 MB. The native binary is
compiled ahead of time in CI (`Dockerfile.native`), and CI runs `scripts/demo.sh` against it
before publishing.

The live API is `https://payledger-api-jazp.onrender.com` (Swagger UI at `/swagger-ui.html`).

## What a visitor sees

Render puts the API to sleep after 15 minutes without traffic and wakes it on the next request.
Waking took 32 seconds when measured (about 18 s to start the container, 14.5 s for the app), and
requests during that window can get 502s. The console treats a 502/503/504 or a request waiting
more than 5 seconds as "Waking the API", keeps retrying every 5 seconds for up to 2 minutes, and
shows the data once the API answers.

## Keeping it awake

A free [cron-job.org](https://cron-job.org) job ("PayLedger API keep-warm", on the personal Gmail
account) pings `/actuator/health/liveness` every 10 minutes from 00:00 to 18:59 UTC (05:30 to
00:29 IST; crontab `*/10 0-18 * * *`, job time zone UTC), so visitors in those hours rarely meet a
sleeping API. That uses about 590 of the workspace's 750 free Render hours a month. Outside those
hours the first visit wakes it. Don't widen the hours: the workspace's other services share the
750.

The first ping each morning can outlast cron-job.org's request timeout while the API boots; it
still wakes it, so the job's failure emails are off. cron-job.org still emails if it disables the
job after repeated failures.

`.github/workflows/keep-warm.yml` runs the same schedule as a backup. GitHub's scheduler starts it
only about once a day, which is why the external job exists.

While the API idles, it lets Neon sleep: the outbox backs off to one query every 30 minutes
(`OUTBOX_MAX_IDLE_POLL_MS`) and wakes the moment a payment writes an event, and idle database
connections close after 60 seconds (`DB_MIN_IDLE`, `DB_IDLE_TIMEOUT_MS`). Without that, the
outbox's twice-a-second poll would use up Neon's 100 free compute-hours in about 16 days.

GitHub can start scheduled runs late when it's busy, and it pauses them after 60 days without
activity in the repository; re-enable the workflow from the Actions tab if that happens.

## One-time setup

You need accounts on Neon, Aiven, Render and Vercel. Signing up to Render and Vercel with
GitHub saves connecting the repository later.

### 1. Neon (Postgres)

1. Create a project in **AWS Asia Pacific (Singapore)**, the region the Render service uses.
   Name the database `payledger`.
2. Open **Connect**, turn off **Connection pooling**, and copy the host, database, user and
   password. Flyway's migration lock needs a direct connection, not the pooler.
3. Write the JDBC URL as `jdbc:postgresql://<host>/payledger?sslmode=require`.

### 2. Aiven (Kafka)

1. Create a Kafka service on the **Free** plan, in the region closest to Singapore that it offers.
2. In **Topics**, create `payledger.transactions` and `payledger.transactions.DLT`, each with
   **2 partitions** (the free plan's limit). The app doesn't create topics on hosted Kafka.
3. On the service's **Overview**, copy the **Service URI** (`host:port`) and download the
   **Access key** (`service.key`), **Access certificate** (`service.cert`) and
   **CA certificate** (`ca.pem`).

Aiven powers off a free service after a long idle spell; power it on again in the console.
While Kafka is off, payments still authorize and capture, and their settlement events wait in
the outbox until Kafka is back.

### 3. The first image

Merge to `main`. The **Native image** job in GitHub Actions pushes
`ghcr.io/hardikdaunderiya/payledger-api`. A new package on GitHub starts private, so open it
once (your GitHub profile → **Packages** → `payledger-api` → **Package settings**) and set its
visibility to **Public** so Render can pull it.

### 4. Render (the API)

1. **New → Blueprint**, pick this repository. Render reads `render.yaml`.
2. Fill in the values it asks for:

   | Key | Value |
   |---|---|
   | `DB_URL` | the JDBC URL from step 1 |
   | `DB_USER`, `DB_PASSWORD` | from Neon |
   | `KAFKA_BOOTSTRAP_SERVERS` | Aiven's Service URI |
   | `SPRING_KAFKA_SSL_KEY_STORE_CERTIFICATE_CHAIN` | the full text of `service.cert` |
   | `SPRING_KAFKA_SSL_KEY_STORE_KEY` | the full text of `service.key` |
   | `SPRING_KAFKA_SSL_TRUST_STORE_CERTIFICATES` | the full text of `ca.pem` |

   Paste each file whole, including the `-----BEGIN` and `-----END` lines.
3. When the deploy finishes, open `https://<service>.onrender.com/actuator/health/liveness`; it
   should answer `{"status":"UP"}`. Swagger UI is at `/swagger-ui.html`.
4. If the service URL isn't `https://payledger-api.onrender.com` (Render adds a suffix when the
   name is taken), put the real one in `frontend/vercel.json` (both destinations),
   `.github/workflows/keep-warm.yml`, the cron-job.org job and the default API URL in
   `scripts/deploy-render.sh`.
5. In the service's **Settings → Deploy Hook**, copy the URL. In GitHub, add it as the
   repository secret `RENDER_DEPLOY_HOOK_URL` (**Settings → Secrets and variables → Actions**).
   From then on every green build of `main` runs `scripts/deploy-render.sh`: it calls the hook
   with the image it just tested, then asks the API's `/actuator/info` for its commit every
   30 seconds until Render is running the new one.

   On the free plan Render can take a long time to launch the new container: 7 to 10 minutes
   on 2026-11-30, with nothing in the logs after "Starting service…" until the app starts. Once
   it took more than 15 minutes, and Render failed the deploy and kept the old version live. So
   if the new commit isn't live 16 minutes after the hook, the script calls the hook again, up
   to 3 attempts, and the build fails only if none of them goes live. To deploy by hand, use
   **Manual Deploy → Deploy latest reference** (CI tags every published image `latest`).

### 5. Vercel (the console)

1. **Add New → Project**, import this repository.
2. Set **Root Directory** to `frontend`. `frontend/vercel.json` supplies the build command,
   output folder and the `/api` forwarding, so nothing else needs setting.
3. Deploy. The console is at `https://<project>.vercel.app`.

## Limits worth knowing

| Service | Free plan limit that matters here |
|---|---|
| Render | Sleeps after 15 idle minutes; 750 instance hours a month (enough for one service) |
| Neon | Storage capped per project; compute scales to zero after 5 idle minutes |
| Aiven | 5 topics of 2 partitions, 250 KiB/s each way; powered off when idle for long |
| Vercel | Hobby plan, for personal non-commercial projects |

Anyone with the console's URL can create accounts and payments and change the stub issuer's
failure rate: it is a public demo with no real money. The secrets live only in Render's
dashboard and GitHub's repository secrets.

## Building the native image locally

```
docker build -f Dockerfile.native -t payledger:native .
```

It takes several minutes and about 6 GB of memory. To run it against the compose stack:

```
docker compose up -d postgres kafka
docker run --rm --network payment-ledger_default -p 8081:8081 \
  -e DB_URL=jdbc:postgresql://postgres:5432/payledger \
  -e KAFKA_BOOTSTRAP_SERVERS=kafka:9092 payledger:native
scripts/demo.sh
```
