# Yippilo Studio — Backend Service

Modular-monolith Spring Boot backend for **Yippilo Studio**, a local-first AI faceless video
production and social-media automation platform. This repository is the standalone, six-module
Maven project described in the backend implementation plan: it provides the identity and
workspace foundation, the versioned `/api/v1` contract, and the infrastructure needed to run the
service locally with PostgreSQL, RabbitMQ, SeaweedFS S3 and an FFmpeg-capable worker.

> **Status:** Phases 1 and 2 of the implementation plan are implemented and tested — including the
> Phase 2 UI identity/workspace slice over HTTP and the frontend toolchain upgrade (Node 26.15.1
> LTS, pnpm 12.30.1, React 19.3.1, Vite 8.4.6, TypeScript 7.1.2, Tailwind CSS 4.3.5) (see
> [Current status](#current-status)). Phases 3–10 (AI provider hub, content studio, media, video
> rendering, social publishing, automation, billing/analytics, hardening) are planned and not yet
> implemented; the reviewed OpenAPI contract already defines their `/api/v1` surface.

## Table of contents

- [Current status](#current-status)
- [Architecture](#architecture)
- [Technology baseline](#technology-baseline)
- [Repository layout](#repository-layout)
- [Quick start (Docker Compose)](#quick-start-docker-compose)
- [Running without Docker](#running-without-docker)
- [Configuration reference](#configuration-reference)
- [API overview](#api-overview)
- [Authentication, sessions and CSRF](#authentication-sessions-and-csrf)
- [Security model](#security-model)
- [Data model and migrations](#data-model-and-migrations)
- [Testing](#testing)
- [Build, formatting and supply chain](#build-formatting-and-supply-chain)
- [Frontend integration](#frontend-integration)
- [Implementation roadmap](#implementation-roadmap)
- [Troubleshooting](#troubleshooting)
- [License](#license)

## Current status

### Phase 1 — runnable backend foundation and test harness ✅

- Six-module Maven reactor (`domain`, `application`, `adapters`, `api`, `worker`, `boot`) with
  enforceable inward-only dependencies (ArchUnit) and one executable release artifact
  (`yippilo-studio-service.jar`).
- Role-aware runtime profiles: `api`, `worker`, `local` (API + worker in one JVM) and `test`.
- `/api/v1` API foundation: RFC 9457 problem-detail errors with stable `code` + `requestId`,
  request correlation (`X-Request-Id` + MDC), bean validation, actuator liveness/readiness probes
  (database + RabbitMQ), Springdoc OpenAPI, Flyway-owned schema with Hibernate mutation disabled.
- Local infrastructure: `compose.yaml` with health-checked PostgreSQL 19, RabbitMQ 4.4.2
  (management), SeaweedFS 4.59 S3 gateway, API, FFmpeg-enabled worker, nginx-proxied frontend,
  optional Mailpit (`mail` profile) and Valkey (`cache` profile); multi-stage Dockerfiles; helper
  scripts; no committed secrets.
- Reviewed OpenAPI contract covering every screen action (`100` paths, `93` schemas) in
  `yippilo-studio-api/src/main/resources/openapi/yippilo-studio-api.yaml`.
- Test harness: JUnit 6, AssertJ, Mockito, Testcontainers 2.0.5 (PostgreSQL 19 + RabbitMQ 4.4.2),
  WireMock 3.13.3, `MockMvc`/`TestRestTemplate`, ArchUnit module/cycle rules, tag-based phase
  selection.

### Phase 2 — identity, workspaces, roles and tenant isolation ✅ (backend)

- Local administrator bootstrap from configuration/env (FR-AUTH-003) with an automatically created
  local workspace, ADMIN membership and default project — only when no user exists yet.
- Database-backed sessions via Spring Session JDBC (`YIPPILO_SESSION` HttpOnly, `SameSite=Lax`
  cookie), session-id rotation on login, cookie CSRF (`XSRF-TOKEN` → `X-XSRF-TOKEN`) on every
  unsafe request, account lockout after repeated failures, audit entries for sign-in events.
- Login, logout, current session, current user, profile/preferences update, controlled
  registration (disabled by default), tokenized email verification and password reset
  (single-use, hashed at rest, expiring tokens; password reset revokes existing sessions).
- Workspace CRUD, memberships and roles (`ADMIN`/`MEMBER`), project CRUD, last-admin protection,
  explicit name confirmation before destructive actions, and strict tenant isolation
  (membership is always derived from the authenticated principal, never from a request field).
- Integration suite proves sessions persist in PostgreSQL, CSRF and invalid-credential denials,
  role enforcement, cross-workspace denial and password-reset session revocation.
- **UI identity/workspace slice (T015/T017):** the SPA's HTTP mode now covers login/session,
  explicit expired-session handling, workspace selector/settings (ADMIN), members/projects,
  workspace creation and profile/preferences; Playwright `@http-phase2` flows verify
  login → workspace update → reload persistence → expired-session notice → cross-workspace denial
  against this Compose stack.

### Not yet implemented (Phases 3–10)

AI provider registry and encrypted credentials, model routing and budget admission, content series
/ topics / scripts, media generation and uploads, FFmpeg video rendering, social OAuth and
publishing, automation scheduler, billing ledgers/analytics, workspace export/deletion, security
hardening and release verification. See [Implementation roadmap](#implementation-roadmap).

## Architecture

The service is a **modular monolith** — one release artifact and one database, with modules that
enforce dependency direction at compile time via ArchUnit. API and worker processes are two roles
of the same executable, selected by Spring profiles.

```text
                    ┌──────────────────────────────────────────────┐
  Browser SPA ────▶ │ nginx (same-origin /api proxy)  or  Vite dev │
                    └──────────────────────┬───────────────────────┘
                                           │ /api/v1, /actuator
                    ┌──────────────────────▼───────────────────────┐
                    │  yippilo-studio-boot  (composition root)     │
                    │   profile: api        profile: worker        │
                    │  ┌──────────────┐    ┌────────────────┐      │
                    │  │ api module   │    │ worker module  │      │
                    │  │ controllers, │    │ RabbitMQ       │      │
                    │  │ security,    │    │ consumers,     │      │
                    │  │ DTOs         │    │ scheduler      │      │
                    │  └──────┬───────┘    └───────┬────────┘      │
                    │         │                    │               │
                    │  ┌──────▼────────────────────▼──────────┐    │
                    │  │ application module (use cases + ports)│   │
                    │  └──────────────────┬───────────────────┘    │
                    │                     │                        │
                    │  ┌──────────────────▼───────────────────┐    │
                    │  │ domain module (pure Java invariants) │    │
                    │  └──────────────────────────────────────┘    │
                    └───────────────────────┬──────────────────────┘
                                            │ ports implemented by adapters
          ┌─────────────────────────────────┼──────────────────────────────────┐
          ▼                                 ▼                                  ▼
  PostgreSQL 19 (Flyway)           RabbitMQ 4.4.2                  SeaweedFS 4.59 S3
  facts, sessions, JSONB           durable jobs (Phases 3–8)       media objects (Phase 5+)
```

### Module boundaries (enforced by ArchUnit)

| Module | May depend on | Responsibility |
|---|---|---|
| `yippilo-studio-domain` | JDK only | Feature-owned domain records/enums and invariants (no Spring, persistence, HTTP or SDK types). |
| `yippilo-studio-application` | `domain` only | Use cases and ports (repository/outbound interfaces). Framework-free; wired in `boot`. |
| `yippilo-studio-adapters` | `application`, `domain` | JDBC persistence (`JdbcClient`), Flyway migrations, password hashing, mail capture, and later provider/storage/messaging adapters. |
| `yippilo-studio-api` | `application`, `domain` | HTTP controllers, DTO mapping, validation, RFC 9457 error handling, web security and Springdoc. |
| `yippilo-studio-worker` | `application`, `domain` | Background execution building blocks, concurrency limits and (from Phase 4+) queue consumers/scheduler. |
| `yippilo-studio-boot` | all runtime modules | Composition root: service wiring, configuration properties, profiles, bootstrap runner and executable packaging. |

Package layout inside each module follows features (`identity`, `workspace`, `provider`, `content`,
`media`, `video`, `social`, `automation`, `billing`) plus a deliberately small `shared` area.
`ArchitectureTest` fails the build if a module depends outward (for example domain → Spring,
api → adapters) or if module slices form a cycle.

### Runtime roles

The same jar runs in three local roles selected with `SPRING_PROFILES_ACTIVE`:

| Profile | Web server | Purpose |
|---|---|---|
| `api` | Yes (port 8080) | HTTP API only. Used by the `api` Compose service. |
| `worker` | No (`spring.main.web-application-type=none`) | Background role. Exits only on graceful shutdown once listener threads exist; currently kept alive by `WorkerProcessKeepAlive`. |
| `local` | Yes | Single-process developer mode: API + worker together. Default profile. |
| `test` | Yes (tests) | Integration-test profile; supplies the bootstrap admin used by Testcontainers tests. |

### Design principles

- **Ports and adapters.** Application services depend only on port interfaces; adapters implement
  them (repositories, password hashing, mail, audit, later AI/S3/RabbitMQ). Use cases are wired
  explicitly as `@Bean`s in `yippilo-studio-boot` so the application module stays framework-free.
- **Explicit persistence.** PostgreSQL access uses `JdbcClient` with explicit SQL, `JSONB` casts
  (`?::jsonb`) and timezone-aware `TIMESTAMPTZ` values, so JSONB/UUID semantics are visible and
  testable. Flyway is the only schema authority; Hibernate schema mutation is disabled.
- **Tenant scope from the principal.** Every workspace-scoped service call checks membership for
  the authenticated user id before touching data; client-supplied workspace ids are never trusted.
- **Truthful status.** Long-running endpoints return a job id and state transitions are persisted;
  failures surface as RFC 9457 errors with stable codes. No mock behaviour is presented as a real
  result in HTTP mode.

## Technology baseline

| Area | Version | Notes |
|---|---|---|
| JVM | Java 25 LTS | Enforced by Maven Enforcer (`[25,)`). |
| Framework | Spring Boot 4.2.1 (Spring Framework 7.1, Spring Security 7.2, Spring Session 4.2) | Boot BOM manages Spring and test dependencies. |
| Build | Maven 3.10.3 via Maven Wrapper (`./mvnw`) | Enforcer requires Maven ≥ 3.9 on the host. |
| Database | PostgreSQL 19 | Real container required for integration tests (no H2 substitute). |
| Messaging | RabbitMQ 4.4.2 (management image) | Boot 4 starter is `spring-boot-starter-rabbitmq`. |
| Object storage | SeaweedFS 4.59 (Apache-2.0) S3 gateway | Replaces archived MinIO; application will depend on an S3-compatible port (Phase 5). |
| Media | FFmpeg (installed in the worker image) | Render worker pipeline arrives in Phase 6. |
| Frontend toolchain | Node.js 26.15.1 LTS (`.nvmrc`), pnpm 12.30.1, React 19.3.1, Vite 8.4.6, TypeScript 7.1.2, Tailwind CSS 4.3.5 | Frontend image builds with `node:26-alpine` + `pnpm@12.30.1` from the committed lockfile. |
| API docs | Springdoc OpenAPI 3.3.1 | `/v3/api-docs`, `/swagger-ui.html`. |
| Tests | JUnit 6.1.3, Mockito 5.x, Testcontainers 2.0.5, WireMock 3.13.3, ArchUnit 1.5.1 | Boot BOM aligned; phase tags. |
| Quality | Spotless 3.12 (Google Java Format), CycloneDX 2.9.3 SBOM, Maven Enforcer 3.6.3 | Run during `verify`. |

## Repository layout

```text
yippilo-studio-service/
├── pom.xml                        # Aggregator POM (Boot 4.2.1 parent, plugin + quality config)
├── mvnw / mvnw.cmd / .mvn/        # Maven Wrapper pinned to Maven 3.10.3
├── compose.yaml                   # Local stack: postgres, rabbitmq, seaweedfs, api, worker, frontend
├── .env.example                   # Safe configuration template (no secrets)
├── docker/
│   ├── Dockerfile                 # Multi-stage build; targets api-runtime and worker-runtime (FFmpeg)
│   ├── frontend.Dockerfile        # Vite build + nginx runtime (same-origin /api proxy)
│   ├── nginx.conf                 # SPA fallback + /api, /actuator, swagger proxy
│   └── seaweedfs/s3.json          # Local S3 identity for the single-node SeaweedFS gateway
├── scripts/
│   ├── local-up.sh                # Generate .env secrets, build, start, wait for readiness
│   ├── local-down.sh              # Stop stack (add --volumes to drop data)
│   ├── seed-local.sh              # Apply idempotent local seed SQL
│   ├── test-local.sh              # Canonical backend + frontend test entry point
│   └── sql/seed-local.sql
├── yippilo-studio-domain/         # Pure Java domain records + invariants (JDK only)
├── yippilo-studio-application/    # Use cases, ports, policies (depends on domain only)
├── yippilo-studio-adapters/       # JDBC repositories, Flyway SQL, hashing, mail, audit
├── yippilo-studio-api/            # REST controllers, DTOs, errors, security, OpenAPI contract
├── yippilo-studio-worker/         # Worker role: concurrency limiter, keep-alive lifecycle
└── yippilo-studio-boot/           # Composition root, profiles, executable packaging
```

Migrations live in
`yippilo-studio-adapters/src/main/resources/db/migration/` (`V001__baseline.sql`,
`V002__identity_and_workspace.sql`). The reviewed API contract lives in
`yippilo-studio-api/src/main/resources/openapi/yippilo-studio-api.yaml`.

## Quick start (Docker Compose)

### Prerequisites

- Docker Engine / Docker Desktop with Compose v2 (the `docker compose` plugin).
- ~4 GB free RAM for the full stack; the worker container is limited to 2 GB / 4 CPUs.
- `openssl` on the host (used by `scripts/local-up.sh` to generate local secrets).
- Internet access on first start to pull images and Maven/npm dependencies during the build.
- Java 25 and Maven are **not** required for the Compose path — the image builds inside
  `maven:3.9.14-eclipse-temurin-25`. Java 25 is only needed to run tests on the host.

### Start the stack

```bash
cd yippilo-studio-service
./scripts/local-up.sh
```

The script:

1. Verifies the Docker daemon is reachable.
2. Copies `.env.example` to the untracked `.env` if missing.
3. Generates `APP_ENCRYPTION_KEY` (base64 32-byte key) and a local administrator password
   (`YIPPILO_BOOTSTRAP_ADMIN_PASSWORD`) if they are not set, writing them only to `.env`.
4. Runs `docker compose -f compose.yaml up --build -d`.
5. Waits for `http://localhost:8080/actuator/health/readiness` and prints the service URLs.

| Service | URL / port | Notes |
|---|---|---|
| Frontend (nginx + SPA) | <http://localhost:3000> | Same-origin proxy for `/api`, `/actuator`, Swagger |
| API | <http://localhost:8080> | Spring Boot (`api` profile) |
| Swagger UI | <http://localhost:8080/swagger-ui.html> | OpenAPI JSON at `/v3/api-docs` |
| Health readiness | <http://localhost:8080/actuator/health/readiness> | Includes PostgreSQL and RabbitMQ |
| RabbitMQ management | <http://localhost:15672> | `RABBITMQ_USERNAME` / `RABBITMQ_PASSWORD` from `.env` |
| PostgreSQL | `localhost:5432` | `POSTGRES_DB` / `POSTGRES_USER` / `POSTGRES_PASSWORD` |
| SeaweedFS S3 | `http://localhost:8333` | Local S3 gateway (credentials in `.env` / `docker/seaweedfs/s3.json`) |

Local administrator credentials are the values in `yippilo-studio-service/.env`:

```bash
grep YIPPILO_BOOTSTRAP_ADMIN_EMAIL .env
grep YIPPILO_BOOTSTRAP_ADMIN_PASSWORD .env
```

The password is hashed with the delegating Spring Security encoder when the first user is created
and is never stored in plaintext or logged. One-time secrets in `.env` should be backed up; the
`.env` file is git-ignored.

### Stop / reset

```bash
./scripts/local-down.sh              # stop containers, keep data volumes
./scripts/local-down.sh --volumes    # stop and delete all local data
```

### Optional profiles

```bash
docker compose -f compose.yaml --profile mail up -d      # Mailpit SMTP capture (:1025, UI :8025)
docker compose -f compose.yaml --profile cache up -d     # Valkey 9.2.2 cache (opt-in only)
```

Valkey is deliberately **not** part of the default stack: PostgreSQL is the source of truth for
durable coordination, and caching is added only if profiling shows a concrete need. Mailpit is
not connected to the current mail adapter. Verification and password-reset messages are written
to the private `yippilo-mail` volume. To retrieve a token locally:

```bash
docker compose exec api ls -1 /var/lib/yippilo/mail
docker compose exec api cat /var/lib/yippilo/mail/mail-EXAMPLE.txt  # replace with a listed filename
```

Treat these files as secrets, restrict access to the Docker volume, and remove expired messages.
For a non-Docker run, messages are written under `./capture/mail` unless `MAIL_CAPTURE_DIR` is set.
An SMTP provider has not been implemented; do not use the local capture adapter for production mail.

### Verifying a running stack manually

```bash
curl -s http://localhost:3000/api/v1/system/info
curl -s http://localhost:8080/actuator/health/readiness
```

## Running without Docker

You still need reachable PostgreSQL 19 and RabbitMQ (for readiness) plus SeaweedFS if you exercise
media later. Then:

```bash
cd yippilo-studio-service
export JAVA_HOME=$(/usr/libexec/java_home -v 25)        # or your Java 25 installation
# Disable the bootstrap admin if you do not want one created:
#   export YIPPILO_BOOTSTRAP_ENABLED=false
export YIPPILO_BOOTSTRAP_ADMIN_PASSWORD='choose-a-local-password'
./mvnw -B -DskipTests package
java -jar yippilo-studio-boot/target/yippilo-studio-service.jar --spring.profiles.active=local
```

`local` runs API + worker in one JVM on port 8080. Override datasource/broker settings with the
environment variables documented below. For a single role, use `--spring.profiles.active=api` or
`--spring.profiles.active=worker` (the worker role starts no HTTP server).

## Configuration reference

All configuration is environment-driven (see `yippilo-studio-boot/src/main/resources/application.yml`
for defaults and relaxed-binding property names). Secrets stay in the untracked `.env` file or the
host environment; they are never committed.

### Infrastructure

| Variable | Default | Purpose |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | `local` (Compose sets `api` / `worker`) | Runtime role / profile selection. |
| `DATABASE_URL` | `jdbc:postgresql://localhost:5432/yippilo` | PostgreSQL JDBC URL. |
| `DATABASE_USERNAME` / `DATABASE_PASSWORD` | `yippilo` / `yippilo` | Database credentials (local defaults). |
| `DATABASE_POOL_MAX` | `10` | Hikari maximum pool size. |
| `RABBITMQ_HOST` / `RABBITMQ_PORT` | `localhost` / `5672` | RabbitMQ coordinates. |
| `RABBITMQ_USERNAME` / `RABBITMQ_PASSWORD` | `yippilo` / `yippilo` | RabbitMQ credentials. |
| `RABBITMQ_PREFETCH` | `4` | Consumer prefetch bound. |
| `RABBIT_HEALTH_ENABLED` | `true` | Whether RabbitMQ contributes to readiness. |
| `SERVER_PORT` | `8080` | API HTTP port. |
| `SESSION_COOKIE_SECURE` | `false` | Set `true` when serving over HTTPS. |

### Object storage (Phase 5+)

| Variable | Default | Purpose |
|---|---|---|
| `STORAGE_ENDPOINT` | `http://localhost:8333` | S3-compatible endpoint (SeaweedFS gateway). |
| `STORAGE_ACCESS_KEY` / `STORAGE_SECRET_KEY` | `yippilo` / `yippilo-secret` | Local S3 identity (matches `docker/seaweedfs/s3.json`). |
| `STORAGE_BUCKET` | `yippilo-media` | Media bucket name. |
| `MEDIA_MAX_UPLOAD_SIZE` | `512MB` | Multipart upload limit. |

### Identity and local administrator bootstrap

| Variable | Default | Purpose |
|---|---|---|
| `YIPPILO_BOOTSTRAP_ENABLED` | `true` | Create the first admin/workspace/project when no user exists. |
| `YIPPILO_BOOTSTRAP_ADMIN_EMAIL` | `admin@yippilo.local` | Bootstrap administrator email. |
| `YIPPILO_BOOTSTRAP_ADMIN_PASSWORD` | *(empty — bootstrap skipped with a warning if unset)* | Bootstrap administrator password; hashed at creation. |
| `YIPPILO_BOOTSTRAP_ADMIN_DISPLAY_NAME` | `Local Administrator` | Bootstrap display name. |
| `YIPPILO_BOOTSTRAP_WORKSPACE_NAME` | `Local Workspace` | Bootstrap workspace name. |
| `YIPPILO_BOOTSTRAP_TIMEZONE` / `YIPPILO_BOOTSTRAP_CURRENCY` | `UTC` / `USD` | Bootstrap workspace defaults. |
| `YIPPILO_ALLOW_REGISTRATION` | `false` | Enables `POST /api/v1/auth/register` (self-registration). Local Playwright cross-workspace tests may opt in for a test stack. |
| `LOGIN_RATE_LIMIT_PER_MINUTE` | `10` (reserved) | Reserved for edge throttling; account lockout is active now. |

Policy values (from `application.yml`): `yippilo.identity.max-failed-logins: 5`,
`lock-duration: 15m`, `verification-token-ttl: 24h`, `password-reset-token-ttl: 30m`.
The integration-test profile (`application-test.yml`) enables the bootstrap admin with a documented
**test-only** fixture password and is never used outside tests.

### Credential encryption keys (Phase 3+)

| Variable | Default | Purpose |
|---|---|---|
| `APP_ENCRYPTION_KEY` | *(empty in `.env.example`, generated by `local-up.sh`)* | Base64 32-byte AES-256-GCM key material; required by the Compose stack. Never commit it. |
| `APP_ENCRYPTION_KEY_VERSION` | `k1` | Active key version for rotation metadata. |

### Mail, providers and rendering

| Variable | Default | Purpose |
|---|---|---|
| `MAIL_ENABLED` | `false` | Reserved for future SMTP integration; the current adapter always captures locally. |
| `MAIL_FROM` | `no-reply@yippilo.local` | Reserved sender address for future SMTP integration. |
| `MAIL_CAPTURE_DIR` | `./capture/mail` | Local capture directory. Compose uses `/var/lib/yippilo/mail` in a named volume; an empty value is reserved for in-memory tests. |
| `FFMPEG_PATH` / `FFPROBE_PATH` | `ffmpeg` / `ffprobe` | Renderer binaries used by the worker image. |
| `RENDER_MAX_CONCURRENT` | `2` | Render concurrency bound in the worker. |

> **Secrets hygiene:** never commit `.env`, API keys or the encryption key. The
> `CapturingMailAdapter` logs only recipient and subject; tokens exist in message bodies and the
> database only as SHA-256 hashes.

## API overview

- Base path: `/api/v1`. Errors use RFC 9457 `application/problem+json` with `type`, `title`,
  `status`, `detail`, `instance`, plus `code` and `requestId`; validation errors include `errors`.
- Request correlation: send `X-Request-Id` (optional, `[A-Za-z0-9._-]{1,80}`) and it is echoed and
  included in error bodies and logs.
- Machine-readable contract: `yippilo-studio-api/src/main/resources/openapi/yippilo-studio-api.yaml`
  (reviewed full surface for all phases; 100 paths / 93 schemas). Runtime docs:
  `/v3/api-docs`, `/swagger-ui.html`.

### Implemented endpoints (Phases 1–2)

| Method | Path | Auth | Notes |
|---|---|---|---|
| GET | `/api/v1/system/info` | Public | Service, version, api version, runtime role, profiles, time. |
| GET | `/api/v1/auth/session` | Public | Session state, current user, active workspace, CSRF token; issues `XSRF-TOKEN`. |
| POST | `/api/v1/auth/login` | CSRF | Email/password → database session cookie; rotates session id; sets active workspace. |
| POST | `/api/v1/auth/logout` | CSRF | Invalidates the session. |
| POST | `/api/v1/auth/register` | CSRF | Controlled registration; `403 REGISTRATION_DISABLED` unless enabled. |
| POST | `/api/v1/auth/verify-email` | CSRF | Consumes a single-use verification token. |
| POST | `/api/v1/auth/password-reset/request` | CSRF | Always `202` for known/unknown emails (no enumeration); emits reset token. |
| POST | `/api/v1/auth/password-reset/confirm` | CSRF | Rotates password, consumes token, revokes existing sessions. |
| GET | `/api/v1/users/me` | Session | Current profile (never returns the password hash). |
| PUT | `/api/v1/users/me` | Session + CSRF | Update display name, email (unique) and preferences JSON. |
| GET | `/api/v1/workspaces` | Session | Paginated workspaces where the user has an active membership. |
| POST | `/api/v1/workspaces` | Session + CSRF | Create workspace (caller becomes ADMIN) + default project. |
| GET | `/api/v1/workspaces/{id}` | Session | Workspace with caller role; non-members get `403 WORKSPACE_ACCESS_DENIED`. |
| PUT | `/api/v1/workspaces/{id}` | Session + CSRF | Update name/timezone/currency (ADMIN only). |
| DELETE | `/api/v1/workspaces/{id}?confirmName=...` | Session + CSRF | ADMIN only; `409 CONFIRMATION_MISMATCH` unless the name matches. |
| GET | `/api/v1/workspaces/{id}/members` | Session | Member list with roles. |
| POST | `/api/v1/workspaces/{id}/members` | Session + CSRF | Add/update member role (ADMIN only; `409 LAST_ADMIN_REQUIRED`). |
| GET | `/api/v1/workspaces/{id}/projects` | Session | Projects in a workspace. |
| POST | `/api/v1/workspaces/{id}/projects` | Session + CSRF | Create project (unique name per workspace). |
| GET / PUT / DELETE | `/api/v1/projects/{id}` | Session (+ CSRF for writes) | Read, rename, delete (ADMIN + `confirmName`). |

Probes: `/actuator/health/readiness`, `/actuator/health/liveness`.

### Error format example

```json
{
  "type": "https://yippilo.local/problems/workspace_access_denied",
  "title": "Access denied",
  "status": 403,
  "detail": "You do not have access to this workspace.",
  "instance": "/api/v1/workspaces/…",
  "code": "WORKSPACE_ACCESS_DENIED",
  "requestId": "3f0c8e72-…"
}
```

Stable codes currently emitted include `VALIDATION_FAILED`, `INVALID_REQUEST`, `INVALID_TOKEN`,
`WEAK_PASSWORD`, `INVALID_CREDENTIALS`, `ACCOUNT_DISABLED`, `ACCOUNT_LOCKED`,
`REGISTRATION_DISABLED`, `EMAIL_ALREADY_EXISTS`, `UNAUTHENTICATED`, `ACCESS_DENIED`,
`WORKSPACE_NOT_FOUND`, `WORKSPACE_ACCESS_DENIED`, `ADMIN_ROLE_REQUIRED`, `PROJECT_NOT_FOUND`,
`PROJECT_NAME_EXISTS`, `CONFIRMATION_MISMATCH`, `LAST_ADMIN_REQUIRED`, `USER_NOT_FOUND`,
`DATA_CONFLICT`, `ROUTE_NOT_FOUND`, `PAYLOAD_TOO_LARGE`, `INTERNAL_ERROR`.

## Authentication, sessions and CSRF

The browser SPA talks to the API on the same origin (Vite dev proxy or nginx `/api` proxy), so the
service uses server-managed cookies instead of bearer tokens in browser storage.

1. **Obtain a CSRF token** — `GET /api/v1/auth/session` returns `{ authenticated, user,
   activeWorkspaceId, csrfToken, sessionExpiresAt }` and sets the readable `XSRF-TOKEN` cookie.
2. **Sign in** — `POST /api/v1/auth/login` with `{ email, password }`, sending the `XSRF-TOKEN`
   cookie plus `X-XSRF-TOKEN` header. On success the response sets the HttpOnly
   `YIPPILO_SESSION` cookie (Spring Session JDBC, stored in `spring_session`), rotates the session
   id, records the principal's active workspace, and returns the session payload.
3. **Call APIs** — session-authenticated requests send the session cookie. Unsafe methods
   (`POST`, `PUT`, `PATCH`, `DELETE`) must also echo the CSRF cookie in `X-XSRF-TOKEN`.
4. **Sign out** — `POST /api/v1/auth/logout` invalidates the session server side.

Session policy (`application.yml`): 8-hour idle timeout, `HttpOnly`, `SameSite=Lax`,
`Secure` controlled by `SESSION_COOKIE_SECURE`. Cleanup runs every 15 minutes. Changing a password
through password reset revokes all of that user's sessions using the Spring Session
principal-name index keyed by immutable user ID. Migration V003 invalidates existing authenticated
sessions indexed by email, so users must sign in again after upgrading.

`curl` example (same flow as the integration tests and the SPA client):

```bash
jar=$(mktemp)
session=$(curl -s -c "$jar" http://localhost:3000/api/v1/auth/session)
csrf=$(printf '%s' "$session" | python3 -c 'import sys,json;print(json.load(sys.stdin)["csrfToken"])')
curl -s -b "$jar" -c "$jar" -H "X-XSRF-TOKEN: $csrf" -H 'Content-Type: application/json' \
  -d '{"email":"admin@yippilo.local","password":"<from .env>"}' \
  http://localhost:3000/api/v1/auth/login
curl -s -b "$jar" http://localhost:3000/api/v1/workspaces
```

## Security model

| Control | Implementation |
|---|---|
| Password storage | Spring Security `DelegatingPasswordEncoder` (BCrypt default) via `PasswordHasher` port. Plaintext passwords never leave the request. |
| Session storage | Spring Session JDBC; session ids are opaque and rotated on sign-in. |
| CSRF | `CookieCsrfTokenRepository` (readable `XSRF-TOKEN`) + `X-XSRF-TOKEN` header required on unsafe methods; `/actuator/**` is GET-only and excluded. |
| Brute force | Per-account lockout: 5 failed logins → 15-minute lock (`ACCOUNT_LOCKED`, 429). Failed/successful sign-ins are audited without secrets. |
| Email tokens | 32-byte random tokens, only SHA-256 hashes stored, expiry + single use, earlier usable tokens invalidated on reissue. |
| Registration | Disabled unless `YIPPILO_ALLOW_REGISTRATION=true` (local first-install uses bootstrap + admin-managed membership). |
| Secret exposure | DTOs never include password hashes; `SecretMasker` exists for Phase 3 credentials; mail adapter logs recipient/subject only. |
| Tenant isolation | Membership resolved from the authenticated principal on every workspace/project operation; cross-tenant access returns `403`. The AI provider registry follows the same rule (FR-WS-004): providers, their health snapshots, discovered models, credentials, task routing and budgets are owned by one workspace — another workspace's provider ids return `404` and its models/health never appear. |
| Role enforcement | ADMIN-only workspace update/delete/member management/project delete; last-admin demotion prevented. |
| Destructive actions | Workspace and project deletion require `confirmName` matching the current name. |
| Error hygiene | Unexpected exceptions are logged server-side and returned as generic `INTERNAL_ERROR` with a request id; no stack traces or internals in responses. |
| Bootstrap safety | Created only when the user table is empty; password comes from environment and is hashed; created admin is email-verified for local use. |

Planned for later phases (called out so the gaps are explicit): AES-256-GCM credential/token
encryption with versioned keys (Phase 3/7), SSRF validation of custom provider URLs (Phase 3),
upload MIME/size validation (Phase 5), FFmpeg argument/path hardening (Phase 6), OAuth state/PKCE
(Phase 7), and the dependency vulnerability/license gate (Phase 10).

## Data model and migrations

Flyway owns the schema (`spring.flyway.enabled=true`, Hibernate schema mutation disabled). All
timestamps are `TIMESTAMPTZ`; identifiers are `UUID`; flexible metadata uses `JSONB`. Media
binaries are never stored in PostgreSQL.

### `V001__baseline.sql`

| Table | Purpose |
|---|---|
| `system_settings` | Key/value JSONB runtime settings. |
| `audit_logs` | Append-only audit trail (`action`, `entity_type`, `entity_id`, JSONB `detail`, `request_id`). Indexed by workspace + time. |
| `notifications` | Persisted user notifications (FR-AUTO-012; populated from Phase 8). |
| `background_jobs` | Durable job state (`job_type`, `queue`, `status`, `progress`, `entity_id`, unique `idempotency_key`, attempts, errors). Indexed by workspace/status and status/updated. |
| `spring_session`, `spring_session_attributes` | Spring Session JDBC schema (database-backed sessions). |

### `V002__identity_and_workspace.sql`

| Table | Key constraints |
|---|---|
| `users` | `id` PK, unique index on `lower(email)`, `password_hash`, `display_name`, `role`, `status`, `email_verified`, `preferences JSONB`, `failed_login_attempts`, `locked_until`, timestamps. |
| `email_tokens` | Unique `token_hash`; per-user/purpose index; `purpose` (`VERIFY_EMAIL`/`PASSWORD_RESET`), `expires_at`, `consumed_at`. |
| `workspaces` | `name`, `workspace_type` (`LOCAL`/`TEAM`), `owner_id`, `timezone`, `currency`; index on owner. |
| `workspace_members` | Composite PK (`workspace_id`, `user_id`), `role` (`ADMIN`/`MEMBER`), `status`; index on user. |
| `projects` | `workspace_id` FK cascade; unique index on `(workspace_id, lower(name))`. |

Later phases add provider/credential/model tables, content series/topics/scripts, media/asset
tables, video projects/scenes/renders, social/publishing tables, automation tables and billing
ledgers exactly as captured in the reviewed OpenAPI schemas and the SRS data model.

## Testing

### Commands

```bash
cd yippilo-studio-service

# 1) Fast gate: unit tests, ArchUnit, slice tests, formatting, SBOM (no Docker needed)
./mvnw -B verify

# 2) Integration gate for one phase against real Testcontainers (Docker required)
./mvnw -B -Pintegration -Dgroups=phase-1 verify
./mvnw -B -Pintegration -Dgroups=phase-2 verify

# 3) All integration tests
./mvnw -B -Pintegration verify
```

`verify` excludes `@Tag("integration")`. The `integration` profile re-enables them and
`-Dgroups=phase-N` narrows the selection. Integration tests start real `postgres:19` and
`rabbitmq:4.4.2` containers once per test JVM, run Flyway and the Spring context against them, and
tear containers down via Ryuk.

### Test inventory and last verified results

| Suite | Scope | Result |
|---|---|---|
| `PageResultTest`, `UserAccountTest`, `WorkspaceTest` | Domain invariants | 9 tests, pass |
| `SecretMaskerTest`, `SecretTokensTest`, `ApplicationExceptionTest` | Application policies/utilities | 5 tests, pass |
| `MigrationResourcesTest` | Flyway resource contract | 2 tests, pass |
| `CapturingMailAdapterTest` | Local message persistence and write-failure handling | 2 tests, pass |
| `ApiExceptionHandlerTest` | RFC 9457 mapping with standalone MockMvc | 2 tests, pass |
| `ConcurrencyLimiterTest` | Worker concurrency bound | 2 tests, pass |
| `ArchitectureTest` | Module dependency + cycle rules (6 rules) | 6 tests, pass |
| `ApiStartupIT` (`@Tag integration`, `phase-1`) | Readiness with real DB/RabbitMQ, public system info + request-id echo, unauthenticated 401 problem+json, OpenAPI document, baseline tables | 5 tests, pass |
| `WorkerRoleStartupIT` (`integration`, `phase-1`) | Same jar boots in non-web worker role against the DB | 1 test, pass |
| `IdentityAndWorkspaceIT` (`integration`, `phase-2`) | Sessions, role and tenant isolation, reset/revocation, concurrent updates, bootstrap and migration | 14 tests, pass |

### What the Phase 2 integration suite asserts

- A successful login writes a row to `spring_session`; the session cookie authenticates
  subsequent requests; logout invalidates it.
- Missing `X-XSRF-TOKEN` on unsafe requests is rejected before controller logic.
- Workspace updates survive a read-back both through the API and via direct SQL inspection.
- A nonmember cannot read a workspace, a `MEMBER` cannot update it, and demoting its only
  `ADMIN` returns `409 LAST_ADMIN_REQUIRED`.
- Concurrent administrator demotions retain one administrator; concurrent login cannot restore an
  outdated password; concurrent uses of a reset token allow exactly one success.
- Password reset: the emailed token is single-use, the old password stops working, the new one
  works, and a session issued before an email change is rejected (`401`) after reset.
- Long email addresses can establish sessions, V003 invalidates legacy email-indexed sessions, and
  concurrent bootstrap attempts create exactly one administrator and workspace.
- Profile updates persist preferences JSON and reject an email already in use (`409`).

## Build, formatting and supply chain

- **Aggregator build** — `./mvnw -B verify` runs Maven Enforcer (Java ≥ 25, Maven ≥ 3.9, duplicate
  dependency ban), compilation with `--release 25`, Surefire tests, Spring Boot repackaging,
  Spotless check and CycloneDX aggregate SBOM.
- **Packaging** — `yippilo-studio-boot/target/yippilo-studio-service.jar` is the single executable
  release artifact (`java -jar`), used by both Docker image targets and local runs.
- **Formatting** — Spotless with Google Java Format. Run `./mvnw spotless:apply` to fix formatting;
  `verify` fails if sources are not formatted.
- **SBOM** — CycloneDX JSON (`schemaVersion 1.6`) is written to the reactor root on `verify`
  (under `target/`, not committed).
- **Dependency management** — Spring Boot 4.2.1 parent/BOM owns Spring, Jackson, JUnit,
  Testcontainers and RabbitMQ versions; non-BOM dependencies (`springdoc-openapi`, `archunit`,
  `wiremock`, `aws-sdk`) are pinned in the root POM properties. No SNAPSHOT or prerelease
  dependencies are used.
- **Known gap:** a blocking license/vulnerability policy gate beyond SBOM generation is planned in
  Phase 10 (`T075`). Until then, scan SBOMs before distributing images.

## Frontend integration

The SPA is the companion `yippilo-studio-ui` project (React 19 + TypeScript + Vite) and selects its
transport explicitly:

| `VITE_API_MODE` | Behaviour |
|---|---|
| `mock` (default) | In-memory prototype transport for all prototype screens. |
| `http` | Calls this backend at `/api/v1` with cookie session + CSRF header. There is no silent fallback: operations not yet migrated raise an explicit error. Wired today: login/session/logout, expired-session return-to-login with a notice, workspace selector (persisted selection), workspace settings/members/projects, workspace creation, profile/preferences (`GET/PUT /api/v1/users/me`), and `GET /api/v1/system/info`. Feature screens migrate in their backend phases. |

Playwright live-stack flows for the identity/workspace slice are documented in the UI repository:

```bash
# against this Compose stack (admin password from .env; set YIPPILO_ALLOW_REGISTRATION=true
# on the stack to exercise the cross-workspace denial flow with a second registered user)
E2E_BASE_URL=http://localhost:3000 E2E_ADMIN_PASSWORD='<bootstrap password>' \
  pnpm test:e2e --grep '@http-phase2'
```

In Docker Compose the SPA is served by nginx on `http://localhost:3000` with `/api`, `/actuator`
and Swagger proxied to the `api` container, keeping cookies first-party. For local UI development
run `pnpm dev` in `yippilo-studio-ui`; `vite.config.ts` proxies `/api` to `http://localhost:8080`
(`VITE_BACKEND_URL` overrides).

## Implementation roadmap

The full plan has ten phases (81 tasks). This repository delivers Phases 1–2 and reserves the
reviewed contract, migrations area and module packages for the remainder:

| Phase | Scope | Status |
|---|---|---|
| 1 | Foundation, API surface, Compose stack, contract, test harness | ✅ implemented |
| 2 | Identity, sessions, profile/preferences, workspaces, roles, isolation | ✅ backend implemented (UI wiring and invite tokens pending) |
| 3 | AI provider registry, AES-GCM credentials, model discovery/routing, usage + spend admission | ⏳ planned |
| 4 | Series, niches, topics (dedupe), scripts/versions/approval, prompt templates, metadata | ⏳ planned |
| 5 | Media uploads to SeaweedFS S3, generation adapters, asset versions, provenance, jobs/SSE | ⏳ planned |
| 6 | Video projects, scene manifest editing, RabbitMQ FFmpeg render, preview/download, retry | ⏳ planned |
| 7 | YouTube/Facebook/Instagram OAuth, encrypted tokens, media delivery, publishing lifecycle | ⏳ planned |
| 8 | Per-series automation, timezone-aware scheduling, budgets, retries/DLQ, notifications | ⏳ planned |
| 9 | Immutable BYOK/managed ledgers, usage exports, dashboard/analytics, workspace export/deletion, key rotation | ⏳ planned |
| 10 | Security hardening, resilience/backup, end-to-end journeys, final review and release gate | ⏳ planned |

The OpenAPI contract already defines the Phase 3–10 endpoints, request/response schemas, job and
error responses, so adapter and controller work can proceed contract-first.

## Troubleshooting

| Symptom | Cause / fix |
|---|---|
| `API did not become ready in time` | Check `docker compose logs api`. Most common: missing `APP_ENCRYPTION_KEY` or `YIPPILO_BOOTSTRAP_ADMIN_PASSWORD` in `.env` (run `scripts/local-up.sh` so they are generated), or PostgreSQL still starting. |
| `yippilo-db` restarts with `PGDATA`/incompatible data errors | PostgreSQL 18+ images expect the volume at `/var/lib/postgresql` (already set in `compose.yaml`). Restore that mount and remove the stale volume: `docker compose down -v`. |
| `seaweedfs` stays `unhealthy` | The S3 gateway answers unauthenticated `GET /` with `403`; the healthcheck accepts any HTTP status. Recreate after config edits: `docker compose up -d --force-recreate seaweedfs`. |
| `worker` container restarts | The worker has no web server and, in Phases 1–2, no listener threads; `WorkerProcessKeepAlive` (`worker & !test` profile) keeps it alive. Check `docker compose logs worker`. |
| `Session repository is required to revoke user sessions` | Run password recovery through the API role with Spring Session JDBC configured and the database available. |
| `Health contributor 'rabbit' ... does not exist` | Boot 4 uses `spring-boot-starter-rabbitmq` for RabbitMQ auto-configuration/health, not `spring-boot-starter-amqp`. |
| Integration tests fail with container/port errors | Ensure Docker is running (`docker info`). Testcontainers pulls `postgres:19` and `rabbitmq:4.4.2` on first run. H2 is not a valid substitute for these gates. |
| `401`/`403` on an unsafe request right after login | Re-fetch `GET /api/v1/auth/session` and echo the current `XSRF-TOKEN` cookie as `X-XSRF-TOKEN`. |
| Forgot local admin password | Use the password-reset endpoint and read the token from the local capture volume/directory as described above. Bootstrap credentials apply only before the first user is created. |
| Reset everything locally | `./scripts/local-down.sh --volumes`, then `./scripts/local-up.sh`. |

## License

No license has been selected for this repository yet. Treat it as proprietary/internal until a
`LICENSE` file is added; do not distribute the backend or its container images without an explicit
licensing decision. Third-party components (Spring Boot, PostgreSQL driver, Flyway, Springdoc,
ArchUnit, WireMock, Testcontainers, SeaweedFS, RabbitMQ, FFmpeg) remain under their respective
licenses; generate and review the SBOM before any distribution.









