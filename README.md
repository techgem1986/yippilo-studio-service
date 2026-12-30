# Yippilo Studio — Backend Service

Modular-monolith Spring Boot backend for **Yippilo Studio**, a local-first AI faceless video
production and social-media automation platform.

> **Status:** **All 10 implementation phases (81/81 plan tasks) plus post-MVP enhancements
> (`V015`–`V017`, workspace-scoped provider registry, in-app OAuth apps, YouTube-only refresh
> tokens, Cloudflare pacing/error mapping, FFmpeg caption/audio/OOM hardening, RabbitMQ generation
> queues, automation narration/music, and SMTP mail adapter) are implemented.** Local MVP gates run
> against deterministic stubs; live third-party provider/social/managed-gateway checks are tracked
> separately in `docs/live-validation.md`.

## Table of contents

- [Current status](#current-status)
- [Architecture](#architecture)
- [Technology baseline](#technology-baseline)
- [Quick start (Docker Compose)](#quick-start-docker-compose)
- [Running without Docker](#running-without-docker)
- [Configuration reference](#configuration-reference)
- [Mail delivery (capture vs SMTP)](#mail-delivery-capture-vs-smtp)
- [Messaging topology (RabbitMQ)](#messaging-topology-rabbitmq)
- [Data model and migrations (`V001`–`V017`)](#data-model-and-migrations-v001v017)
- [Testing](#testing)
- [Build, formatting and supply chain](#build-formatting-and-supply-chain)
- [Operations and scripts](#operations-and-scripts)
- [Known gaps](#known-gaps)

## Current status

| Phase | Scope | Status |
|---|---|---|
| 1 | Six-module Maven reactor, `/api/v1` RFC 9457 foundation, Compose stack, OpenAPI contract (106 paths), ArchUnit + Testcontainers + WireMock harness | ✅ implemented |
| 2 | Local admin bootstrap, Spring Session JDBC (`YIPPILO_SESSION`, user UUID principal `V003`), CSRF, email tokens, workspaces, roles, projects, tenant isolation | ✅ implemented |
| 3 | AI provider hub: AES-256-GCM credentials, key rotation, SSRF guard, 8 adapters, workspace-scoped registry/models (`V015`), task routing, Cloudflare throttling, spend admission | ✅ implemented |
| 4 | Content studio: niches, series, deduped topics, scripts with immutable versions, inline `[SCENE n]` + hook/CTA folding, prompt templates, approvals | ✅ implemented |
| 5 | Media library: SeaweedFS S3 uploads (magic-byte sniffing, `NoopMalwareScanner`), signed downloads, routed image/video-clip/narration/music/subtitle generation, regeneration, SSE job events, stale-job recovery | ✅ implemented |
| 6 | Video projects & rendering: optimistic scene manifest, RabbitMQ render queue, FFmpeg composition (timed band-sized captions, `NarrationTimeline` pause snapping, blurred backdrop for stills, sidechain-ducked stereo music, two-pass `loudnorm` `-14 LUFS`, BT.709), ffprobe check, immutable render history, preview/download/thumbnail streaming | ✅ implemented |
| 7 | Social OAuth & publishing: Google/Meta OAuth (state + PKCE), in-app encrypted OAuth apps (`V016`) with env precedence, YouTube-only refresh tokens (`V017`), media delivery + reachability probe, YouTube/Facebook/Instagram adapters, duplicate protection, engagement snapshots | ✅ implemented |
| 8 | Automation engine: per-series DAILY/WEEKLY schedules (IANA TZ, DST-safe), atomic slot claims, workflow (topic → script → gate → project → scene images + best-effort voiceover/music → gate → render → publishing), pause + notifications on budget/account boundaries, restart recovery | ✅ implemented |
| 9 | Billing & lifecycle: append-only `BYOK`/`MANAGED` ledgers (`RESERVE`/`DEBIT`/`RELEASE`/`REFUND`/`TOPUP`), reconciliation, CSV/JSON usage export, dashboard/activity, analytics, runtime settings, dev reset, ADMIN export & deletion with S3 cleanup | ✅ implemented |
| 10 | Security headers, client-error RFC 9457 mapping, `SecurityControlsIT`, backup/restore scripts, latency baseline script, operations/live-validation docs | ✅ implemented |
| Post-10 | Async RabbitMQ queues for topic/script/media generation (`yippilo.{topic,script,media}.jobs`), SMTP mail adapter (`MAIL_ENABLED=true`), narration & music generation inside `AutomationWorkflowService` | ✅ implemented |

## Architecture

One executable jar (`yippilo-studio-boot/target/yippilo-studio-service.jar`) runs in role-specific
modes selected by `SPRING_PROFILES_ACTIVE` (`api`, `worker`, `local`, `local-models`, `test`).
Dependencies point strictly inward and are enforced by `ArchitectureTest`:

| Module | Allowed dependencies | Responsibility |
|---|---|---|
| `yippilo-studio-domain` | JDK only | Pure Java records, enums, invariants |
| `yippilo-studio-application` | `domain` (+ `javax.imageio`) | Use cases, policies, ports |
| `yippilo-studio-adapters` | `application`, `domain` | `JdbcClient` SQL repositories, Flyway, 8 AI adapters, social OAuth/publish, S3, FFmpeg, AES-256-GCM, capture/SMTP mail, RabbitMQ publishers |
| `yippilo-studio-api` | `application`, `domain` | 24 REST controllers, DTOs, security, RFC 9457 errors, Springdoc, OpenAPI YAML (106 paths) |
| `yippilo-studio-worker` | `application`, `domain` | `RenderJobConsumer`, `GenerationJobConsumer`, `AutomationSchedulerLoop`, `ConcurrencyLimiter`, `WorkerProcessKeepAlive` |
| `yippilo-studio-boot` | all modules | Composition root, `@Configuration` beans, properties, profiles, Testcontainers ITs |

### Built-in AI provider adapters (8)

- `cloudflare_workers_ai` (TEXT, IMAGE, SPEECH, TRANSCRIBE — requires replacing `YOUR_ACCOUNT_ID`; per-account pacing + `3040` capacity retries)
- `deepgram` (SPEECH, TRANSCRIBE)
- `elevenlabs` (SPEECH, MUSIC — `/v1/voices` resolution, `music_v1` catalog entry, scoped-key `/v1/models` fallback)
- `google_gemini` (TEXT, IMAGE, VIDEO — family-based approximate pricing snapshots on discovered text models)
- `huggingface` (TEXT, IMAGE — `https://router.huggingface.co`, migrated in `V008`)
- `openrouter` (TEXT, IMAGE — live pricing + balance snapshot)
- `pollinations` (IMAGE — static catalog)
- `openai_compatible` (TEXT, IMAGE — custom SSRF-guarded endpoints)

## Technology baseline

| Area | Version |
|---|---|
| Java / Maven | Java 25 LTS / Maven Wrapper 3.10.3 |
| Framework | Spring Boot 4.2.1 (Spring 7.1, Security 7.2, Session JDBC 4.2, Jackson 3 `tools.jackson`) |
| Database / Messaging / Storage | PostgreSQL 19 (Flyway) · RabbitMQ 4.4.2 · SeaweedFS 4.59 S3 |
| Rendering | FFmpeg + `fonts-dejavu-core` (worker image; compose memory limit `3G`, `RENDER_MAX_CONCURRENT=1`) |
| Quality & Docs | Spotless 3.12 (Google Java Format), CycloneDX 2.9.3 SBOM, Springdoc OpenAPI 3.3.1, ArchUnit 1.5.1 |
| AWS SDK / WireMock | AWS SDK v2 2.61.7 · WireMock 3.13.3 |

## Quick start (Docker Compose)

```bash
cd yippilo-studio-service
./scripts/local-up.sh      # generates .env secrets, builds images, waits for readiness
```

Default endpoints: UI `http://localhost:3000`, API `http://localhost:8080`, Swagger
`http://localhost:8080/swagger-ui.html`, RabbitMQ `http://localhost:15672`, SeaweedFS S3
`http://localhost:8333`.

```bash
./scripts/local-down.sh                  # stop (add --volumes to delete data)
docker compose --profile mail up -d      # start Mailpit (:1025 SMTP, :8025 UI)
docker compose --profile cache up -d     # optional Valkey 9.2.2 (unused by default)
```

Local admin credentials are generated into the untracked `.env` (`YIPPILO_BOOTSTRAP_ADMIN_EMAIL` /
`YIPPILO_BOOTSTRAP_ADMIN_PASSWORD`).

## Running without Docker

Requires reachable PostgreSQL 19, RabbitMQ 4.4.2, SeaweedFS S3, and FFmpeg/ffprobe on `PATH` for
the `local` profile:

```bash
cd yippilo-studio-service
export YIPPILO_BOOTSTRAP_ADMIN_PASSWORD='choose-a-local-password'
./mvnw -B -DskipTests package
java -jar yippilo-studio-boot/target/yippilo-studio-service.jar --spring.profiles.active=local
```

## Configuration reference

Key environment variables (see `yippilo-studio-boot/src/main/resources/application.yml` and
`.env.example` for the complete list):

- **Database / RabbitMQ / Storage**: `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD`,
  `RABBITMQ_HOST`, `RABBITMQ_PORT`, `RABBITMQ_USERNAME`, `RABBITMQ_PASSWORD`, `RABBITMQ_PREFETCH`,
  `STORAGE_ENDPOINT`, `STORAGE_PUBLIC_ENDPOINT` (used inside presigned URLs), `STORAGE_ACCESS_KEY`,
  `STORAGE_SECRET_KEY`, `STORAGE_BUCKET`.
- **Security & Identity**: `APP_ENCRYPTION_KEY` (32-byte base64, format `k1:<b64>[,k2:<b64>]`),
  `APP_ENCRYPTION_KEY_VERSION`, `YIPPILO_ALLOW_REGISTRATION`, `YIPPILO_BOOTSTRAP_ADMIN_*`,
  `SESSION_COOKIE_SECURE`.
- **Providers & Throttling**: `YIPPILO_PROVIDERS_ALLOW_LOOPBACK_ENDPOINTS`,
  `YIPPILO_PROVIDERS_MAX_INPUT_TOKENS`, `YIPPILO_PROVIDERS_MAX_OUTPUT_TOKENS`,
  `YIPPILO_CLOUDFLARE_REQUESTS_PER_MINUTE`, `YIPPILO_CLOUDFLARE_IMAGE_REQUESTS_PER_MINUTE`,
  `YIPPILO_CLOUDFLARE_IMAGE_MIN_INTERVAL`, `YIPPILO_CLOUDFLARE_CAPACITY_RETRIES`.
- **Jobs, Rendering & Automation**: `GENERATION_MAX_CONCURRENT` (default `4`),
  `RENDER_MAX_CONCURRENT` (`2` default; `1` in Compose), `RENDER_TIMEOUT`, `FFMPEG_PATH`,
  `FFPROBE_PATH`, `YIPPILO_AUTOMATION_POLL_INTERVAL_MS`, `YIPPILO_PUBLISH_POLL_INTERVAL_MS`.
- **Social OAuth**: `YIPPILO_SOCIAL_GOOGLE_CLIENT_ID/SECRET`,
  `YIPPILO_SOCIAL_META_CLIENT_ID/SECRET`, `YIPPILO_SOCIAL_META_INSTAGRAM_INSIGHTS` (`false` by
  default), `YIPPILO_OAUTH_CALLBACK_BASE_URL`, `YIPPILO_FRONTEND_BASE_URL`,
  `YIPPILO_SOCIAL_RELAY_BASE_URL`.
- **Mail**: `MAIL_ENABLED`, `MAIL_FROM`, `MAIL_CAPTURE_DIR`, `SMTP_HOST`, `SMTP_PORT`,
  `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_AUTH`, `SMTP_STARTTLS`.

## Mail delivery (capture vs SMTP)

`MailPort` has two mutually exclusive Spring-conditional adapters:

- **`CapturingMailAdapter`** (`MAIL_ENABLED=false`, default) — writes messages to
  `MAIL_CAPTURE_DIR` (`/var/lib/yippilo/mail` in Compose) or in-memory during tests.
- **`SmtpMailAdapter`** (`MAIL_ENABLED=true`) — sends plain-text messages through Spring's
  `JavaMailSender` using `SMTP_HOST`/`SMTP_PORT`/`SMTP_USERNAME`/`SMTP_PASSWORD`/`SMTP_AUTH`/
  `SMTP_STARTTLS`. Works with Mailpit (`docker compose --profile mail up -d`, `SMTP_HOST=mailpit`,
  `SMTP_PORT=1025`) or any production SMTP relay.

Neither adapter logs message bodies or verification/reset tokens.

## Messaging topology (RabbitMQ)

All asynchronous queues share the durable direct exchange `yippilo.jobs`:

| Queue | Routing key | Consumer | Concurrency limiter |
|---|---|---|---|
| `yippilo.topic.jobs` | `topic` | `GenerationJobConsumer` | `generationConcurrencyLimiter` (`GENERATION_MAX_CONCURRENT`, default `4`) |
| `yippilo.script.jobs` | `script` | `GenerationJobConsumer` | `generationConcurrencyLimiter` |
| `yippilo.media.jobs` | `media` | `GenerationJobConsumer` | `generationConcurrencyLimiter` |
| `yippilo.render.jobs` | `render` | `RenderJobConsumer` | `renderConcurrencyLimiter` (`RENDER_MAX_CONCURRENT`, Compose `1`) |

HTTP endpoints validate preconditions synchronously, insert a `QUEUED` `background_jobs` row,
publish the JSON payload, and return `202 Accepted`. Clients poll `GET /api/v1/jobs/{jobId}` or
stream `GET /api/v1/jobs/{jobId}/events` (SSE). Consumers acknowledge after recording success or
failure (`default-requeue-rejected: false`) so poison messages cannot loop endlessly.
`AutomationWorkflowService` executes generation inline inside the worker run (avoiding
worker self-deadlock) while persisting the same durable `background_jobs` rows.

## Data model and migrations (`V001`–`V017`)

Flyway owns all schema changes under `yippilo-studio-adapters/src/main/resources/db/migration/`:

- `V001` baseline (`system_settings`, `audit_logs`, `notifications`, `background_jobs`, `spring_session*`)
- `V002`–`V003` identity, email tokens, workspaces, members, projects, UUID session principal
- `V004`–`V005` AI providers, credentials, models, workspace-scoped task routing, budgets, reservations, usage, balances
- `V006` content studio (`niches`, `content_series`, `topics`, `scripts`, `script_versions`, `prompt_templates`, `prompt_versions`)
- `V007`–`V009` workspace-scoped provider catalog removals & Hugging Face router URL migration
- `V010` media library (`media_assets`, `media_asset_versions`)
- `V011` video projects (`video_projects`, `video_scenes`, `video_renders`)
- `V012` social publishing (`oauth_states`, `social_accounts`, `media_delivery_config`, `publishing_jobs`, `publishing_attempts`, `engagement_snapshots`)
- `V013` automation (`automation_configs`, `automation_runs`) & unread notification index
- `V014` billing (`billing_accounts`, append-only `credit_transactions`, `reconciliation_entries`)
- `V015` workspace-scoped `ai_providers` & `provider_models`
- `V016` platform-level encrypted `social_oauth_apps`
- `V017` YouTube-only refresh tokens

## Testing

```bash
cd yippilo-studio-service
./mvnw -B verify                                  # unit, ArchUnit, Spotless, SBOM (no Docker)
./mvnw -B -Pintegration -Dgroups=phase-8 verify   # single phase integration gate (Docker)
./mvnw -B -Pintegration verify                    # full Testcontainers integration suite
./mvnw spotless:apply                             # auto-format with Google Java Format
```

## Build, formatting and supply chain

- `./mvnw -B verify` runs Maven Enforcer (Java ≥ 25, Maven ≥ 3.9, duplicate dependency ban), unit
  and ArchUnit tests, Spotless check, and CycloneDX JSON SBOM (`target/yippilo-studio-sbom.json`).
- Docker multi-stage build (`docker/Dockerfile`) produces both `api-runtime` (no FFmpeg) and
  `worker-runtime` (FFmpeg + `fonts-dejavu-core`) from the same jar.

## Operations and scripts

| Script | Purpose |
|---|---|
| `scripts/local-up.sh` | Generate `.env` secrets if missing, build images, start stack, wait for readiness |
| `scripts/local-down.sh` | Stop stack (add `--volumes` to drop data) |
| `scripts/backup.sh` | PostgreSQL custom dump + SeaweedFS tar + `chmod 600` `.env` copy into `./backups` |
| `scripts/restore.sh` | Confirmed restore of DB and SeaweedFS volume (normalizes `/data` ownership to `0:0`) |
| `scripts/load-check.sh` | Latency baseline (`min`/`avg`/`p95`) across key endpoints |
| `scripts/social-stub.sh` | Local OAuth/YouTube stub on `:9999` (`start` / `status` / `stop`) |
| `scripts/seed-local.sh` | Apply idempotent local seed SQL |

See `../docs/operations.md` and `../docs/live-validation.md` for full runbooks.

## Known gaps

- Managed AI billing awaits the hosted gateway contract (`MANAGED_BILLING_UNAVAILABLE`).
- Live third-party validation (real AI keys, Google/Meta OAuth apps, public HTTPS media delivery) is
  opt-in and not executed by default gates.
- Malware scanning uses `NoopMalwareScanner` (`SKIPPED` locally).
- Render/publish jobs do not take their own credit reservations; no FX conversion between currencies.
- Usage export is capped at 10,000 rows (non-streaming).
- No `LICENSE` file has been selected yet; treat as proprietary/internal.
