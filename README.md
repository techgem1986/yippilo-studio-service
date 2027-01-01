# Yippilo Studio — Backend Service

Modular-monolith Spring Boot backend for **Yippilo Studio**: AI video production and social
publishing across YouTube, Facebook and Instagram.

Deep documentation lives in the knowledge base — start with
[`../docs/knowledge-base/01-architecture-and-modules.md`](../docs/knowledge-base/01-architecture-and-modules.md);
this README covers what you need to build, run and test the service.

## Modules

| Module | Contents |
|---|---|
| `yippilo-studio-domain` | Pure Java records, enums and invariants (no framework code) |
| `yippilo-studio-application` | Use cases, policies and inbound/outbound ports |
| `yippilo-studio-adapters` | `JdbcClient` repositories, Flyway migrations, AI provider / social / S3 / FFmpeg / AES-GCM adapters, RabbitMQ publishers |
| `yippilo-studio-api` | REST controllers, DTOs, Spring Security, RFC 9457 error handling, OpenAPI |
| `yippilo-studio-worker` | RabbitMQ consumers (render + generation), automation and publishing schedulers, concurrency limiters |
| `yippilo-studio-boot` | Composition root: `@Configuration` wiring, properties, profiles, integration tests |

Dependencies point strictly inward and are enforced by ArchUnit. One artefact
(`yippilo-studio-boot/target/yippilo-studio-service.jar`) runs as any runtime role:
`--yippilo.runtime.role=api|worker|local` (or the `api` / `worker` / `local` profiles).

## Technology baseline

Java 25 · Spring Boot 4.2.1 (Spring Framework 7.1, Security 7.2, Session JDBC 4.2) · Jackson 3 ·
PostgreSQL 19 with Flyway (`V001`–`V023`, no ORM) · RabbitMQ 4.4.2 · SeaweedFS 4.59 (S3 API) ·
FFmpeg + `fonts-dejavu-core` (worker image only) · Springdoc OpenAPI 3.3.1 · ArchUnit, WireMock,
Testcontainers, Spotless (Google Java Format), CycloneDX SBOM.

## Quick start (Docker Compose)

```bash
./scripts/local-up.sh      # generates .env secrets, builds images, waits for readiness
./scripts/local-down.sh    # stop (add --volumes to drop data)
./scripts/backup.sh        # PG dump + SeaweedFS tar + .env copy into ./backups
./scripts/restore.sh <db.dump> [<objects.tar.gz>]   # stop api/worker/frontend first
./scripts/load-check.sh 20 # latency baseline (min/avg/p95)
./scripts/social-stub.sh start|status|stop          # local OAuth/YouTube stub on :9999
./scripts/promote-admin.sh <email>                  # grant the ADMIN persona to an account
```

Services: API `:8080` (Swagger at `/swagger-ui.html`), UI `:3000`, RabbitMQ management `:15672`,
PostgreSQL `:5432`, SeaweedFS S3 `:8333`. Optional Compose profiles: `mail` (Mailpit) and `cache`
(Valkey; the cache starter is not enabled in `pom.xml`).

`scripts/local-up.sh` generates `APP_ENCRYPTION_KEY` and the bootstrap administrator password in the
untracked `.env` when they are missing. **Back `.env` up with every database dump** — without the
encryption key the stored provider credentials and OAuth tokens cannot be decrypted.

## Configuration

All settings have safe defaults in `yippilo-studio-boot/src/main/resources/application.yml` and are
overridable by environment variables; `.env.example` documents the full set.

### Firebase authentication

1. Enable Email/Password and Google in Firebase Authentication and authorize the frontend domain.
   Yippilo sends a verification email to password users and requires a verified email on sign-in.
2. Set `FIREBASE_ENABLED=true`, `FIREBASE_PROJECT_ID`, and either
   `FIREBASE_SERVICE_ACCOUNT_JSON` or `FIREBASE_SERVICE_ACCOUNT_PATH`. With Compose, set
   `FIREBASE_SERVICE_ACCOUNT_FILE` to the host key path and `FIREBASE_SERVICE_ACCOUNT_PATH` to
   `/run/secrets/firebase-admin.json`; Compose mounts the key read-only in both service containers.
   Keep the key outside the repository and restrict its permissions. Never commit it.
3. Set the `VITE_FIREBASE_*` web configuration values in `.env` (see `.env.example`), then rebuild
   the frontend image. The web configuration is public and is embedded at build time; it must
   refer to the same Firebase project as the backend.
4. Create an account and verify its email, then run `scripts/promote-admin.sh <email>` to grant
   admin access. Sign in again to refresh the role.

Firebase mode disables local password endpoints and local administrator bootstrap. New Firebase
identities create MEMBER accounts irrespective of `YIPPILO_ALLOW_REGISTRATION`; existing accounts
are not automatically linked by email. Existing local sessions are invalidated in Firebase mode.
Yippilo keeps its own session cookie and role-based authorization. Firebase token revocation is
checked when a session is created, not continuously during an existing Yippilo session. Firebase
account deletion in Settings is not yet supported; do not enable this integration for production
until those workflows and end-to-end Firebase configuration have been validated.

The most important settings are:

| Variable | Default | Purpose |
|---|---|---|
| `APP_ENCRYPTION_KEY` | *(required)* | Versioned AES-256-GCM master keys, `k1:<base64>` |
| `DATABASE_URL` / `DATABASE_USER` / `DATABASE_PASSWORD` | local Postgres | JDBC connection |
| `RABBITMQ_HOST` / `RABBITMQ_PREFETCH` | `localhost` / `4` | Job queues (`default-requeue-rejected: false`) |
| `STORAGE_ENDPOINT` / `STORAGE_PUBLIC_ENDPOINT` | `http://localhost:8333` | Internal S3 API / public presigned URLs |
| `YIPPILO_BOOTSTRAP_ADMIN_EMAIL` / `..._PASSWORD` | `admin@yippilo.local` / *(empty)* | Local administrator bootstrap (only when `users` is empty) |
| `YIPPILO_ALLOW_REGISTRATION` | `false` | Enables `POST /api/v1/auth/register` |
| `YIPPILO_SOCIAL_GOOGLE_*` / `YIPPILO_SOCIAL_META_*` | *(empty)* | OAuth developer apps; when set they lock the in-app setting |
| `RENDER_MAX_CONCURRENT` / `RENDER_TIMEOUT` | `2` (`1` in Compose) / `10m` | Worker render concurrency and timeout |

Mail: `yippilo.mail.enabled=true` plus `SMTP_*` sends real mail (`SmtpMailAdapter`); by default
`CapturingMailAdapter` writes messages to `yippilo.mail.capture-dir` (or only logs the recipient and
subject).

## Messaging topology

`yippilo.jobs` (durable direct exchange) fans out to `yippilo.render.jobs`, `yippilo.topic.jobs`,
`yippilo.script.jobs` and `yippilo.media.jobs`. The API role records a durable `background_jobs` row,
publishes the JSON message and answers `202 Accepted`; clients poll `GET /api/v1/jobs/{jobId}` or
stream `GET /api/v1/jobs/{jobId}/events` (SSE). Consumers acknowledge after processing so a poison
message cannot loop, and abandoned jobs are reconciled at startup.

## Data model and migrations

Flyway owns the schema under `yippilo-studio-adapters/src/main/resources/db/migration/` (`V001`–`V023`).
There are no workspaces: every per-user table is keyed by `user_id`, and the AI provider hub is a
single platform-wide registry owned by administrators. Adding a migration means creating the next
`V024__...sql`; never edit an applied migration. Full table reference:
[`../docs/knowledge-base/02-data-model-and-migrations.md`](../docs/knowledge-base/02-data-model-and-migrations.md).

## Testing

```bash
./mvnw -B verify                                  # unit, ArchUnit, Spotless, SBOM (no Docker)
./mvnw -B -Pintegration verify                    # Testcontainers integration suite (Docker)
./mvnw -B -Pintegration -Dgroups=phase-2 verify   # one tagged group
./mvnw spotless:apply                             # Google Java Format
```

Build, formatting and supply chain: `./mvnw verify` runs Maven Enforcer (Java ≥ 25, Maven ≥ 3.9,
duplicate dependency ban), unit + ArchUnit tests, Spotless check and the CycloneDX JSON SBOM. The
multi-stage `docker/Dockerfile` produces both the `api-runtime` (no FFmpeg) and `worker-runtime`
(FFmpeg + `fonts-dejavu-core`) images from the same jar.

## Known gaps

- Managed AI billing awaits a hosted gateway contract (`MANAGED_BILLING_UNAVAILABLE`).
- Live third-party validation (real AI keys, Google/Meta OAuth apps, public HTTPS media delivery) is
  opt-in and not part of the default gates — see
  [`../docs/knowledge-base/10-live-validation.md`](../docs/knowledge-base/10-live-validation.md).
- Malware scanning uses `NoopMalwareScanner` (`SKIPPED` locally).
- Renders, publishes and automation runs do not take their own credit reservations; there is no FX
  conversion between ledger currencies.
- Usage export is capped at 10,000 rows (non-streaming).
- No `LICENSE` file has been selected yet; treat as proprietary/internal.

