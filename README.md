# Aionn Identity Service

Identity and account-lifecycle microservice for the Aionn platform, built with Java 21 and Spring Boot 4.1.2. It owns users, credentials, sessions, roles, addresses, preferences, consents, KYC, MFA, agent identities, feedback, legal documents, geographic reference data, and privacy requests. It does not own merchant, catalog, order, payment, or notification data; those stay behind shared contract ports and integration events.

## Architecture

The service exposes REST APIs under `/api/v1/**` on port `8081` and internal contract RPC endpoints under `/internal/rpc/identity/**` for other services. State lives in PostgreSQL (`aionn_identity`), Redis, and a Kafka outbox topic; external providers handle KYC (Shufti), media (Cloudinary), and Google sign-in/CAPTCHA verification.

```mermaid
flowchart LR
    Client["Clients via gateway"] --> API["aionn-identity-service :8081"]
    Other["Other services"] -->|"/internal/rpc/identity/**"| API

    API --> App["Application services / use cases"]

    App --> PG[("PostgreSQL · aionn_identity")]
    App --> Redis[("Redis · sessions · OTP · rate limits")]
    App --> Kafka["Kafka · aionn.identity.identity-events.v1"]
    App --> Notify["aionn-notification-service"]
    App --> Ordering["aionn-ordering-service"]
    App --> Catalog["aionn-catalog-service"]
    App --> Shufti["Shufti KYC"]
    App --> Cloudinary["Cloudinary"]
    App --> Google["Google tokeninfo / CAPTCHA"]
```

Service map:

- `aionn-identity-service` (`SERVER_PORT`, default `8081`): REST API plus internal contract RPC.
- PostgreSQL database `aionn_identity` (Flyway migrations): users, roles, sessions, social links, KYC, MFA, consents, agent identities, preferences, feedback, legal documents, geography, addresses, deletion/export requests, and the shared outbox table.
- Redis: refresh-token store (hashed, rotated), access-token blacklist, registration/OTP sessions, rate limits, TOTP replay guard, and geography cache.
- Kafka topic `aionn.identity.identity-events.v1`: identity integration events published through the transactional outbox.
- Outbound contract calls: `IdentityNotificationPort` (notification service sends OTP/security messages), `OrderQueryPort` and `MerchantQueryPort` (account-deletion guard checks).
- Inbound contract ports exposed through internal RPC: user profiles, user roles (query/command), addresses, address lookup, access-token verification, agent credentials, KYC verification status, support agents, notification preferences, and notification recipient resolution.
- External providers: Shufti (KYC sessions, status refresh, signed webhook), Cloudinary (avatar/return-evidence upload signatures, private KYC documents), Google (social token verification, reCAPTCHA).

## What it does

- **Registration:** phone-number registration with CAPTCHA check, IP/phone rate limits, OTP session in Redis, resend cooldown, OTP verification, and atomic account creation with password policy and terms acceptance. OTP delivery is delegated to the notification service.
- **Authentication and sessions:** login by email/phone/username + password, optional MFA code, Google social login, short-lived HS256 access tokens (`jti`, `sid`, `roles` claims), opaque rotating refresh tokens with reuse detection, persistent sessions, session listing/revocation, logout and logout-all, account lockout after failed logins. Access tokens are validated against signature/issuer, token blacklist, session state, and user status.
- **MFA:** TOTP setup with encrypted secret, enable/disable, hashed one-time backup codes, and replay protection.
- **Profile and account:** view profile, display name/avatar updates, email/phone verification and change flows with OTP challenges, saved addresses (CRUD + default), user preferences (general/notifications/AI privacy), and versioned consent records.
- **KYC:** user KYC profiles with Shufti-managed verification sessions and signed webhook updates; admin queue, analytics, and review endpoints. When the managed provider is enabled, manual KYC approvals/rejections are rejected.
- **Agent identities:** create agent API keys (returned once, stored as SHA-256 hash), manage JSON permissions, suspend/resume/revoke, and view agent audit logs.
- **Account deletion and data export:** deletion request requires password confirmation, MFA when enabled, no open buyer/merchant orders, and a configurable grace period before a scheduled worker tombstones the account, removes personal/KYC data, revokes sessions, and emits `AccountDeleted`; users can cancel during the grace period. Completed deletions stay in `account_deletion_requests` for a 7-day retention window and a ShedLock-protected scheduler periodically re-publishes `AccountDeleted` with a fresh event id (every 10 minutes during the first hour, hourly up to 24 hours, then every 6 hours) so consumers can erase rows written in flight after the first cleanup pass (eventual late-write fencing). Data export requests are processed asynchronously and polled by request ID.
- **Admin and operations:** user listing/detail/analytics, role and status changes, account unlock, admin KYC and feedback queues, and feedback reply/status handling. Roles are `BUYER`, `MERCHANT`, `CARRIER`, `AI_AGENT`, `CS_ADMIN`, and `SYSTEM_ADMIN`.
- **Content and reference data:** feedback submission/listing, versioned legal documents (localized), geography reference data (countries/provinces/districts/wards) with two-tier caching, and signed Cloudinary upload signatures for avatars and return evidence.
- **Observability:** Actuator health/info/metrics/Prometheus, Micrometer HTTP histograms, structured logging, and OpenTelemetry traces over OTLP.

## API surface

All REST responses use the shared `ApiResponse<T>` envelope. Protected endpoints require a valid `Authorization: Bearer <access token>`; admin endpoints also enforce role authorities.

| Route group | Purpose |
| --- | --- |
| `/api/v1/registrations` | Initiate, verify OTP, resend OTP, complete registration. |
| `/api/v1/auth` | CSRF token, login, social login, refresh token; authenticated session list/revoke, logout, logout-all. |
| `/api/v1/auth/social-links` | List, link, and unlink social accounts (authenticated). |
| `/api/v1/users/me` | Profile, avatar/display name, email/phone OTP verification and change, deletion requests, data export requests/status (authenticated). |
| `/api/v1/addresses` | List/create/update/delete addresses and set default (authenticated). |
| `/api/v1/geography` | Countries, provinces, districts, wards lookup. |
| `/api/v1/preferences` | Read preferences; update general, notification, and AI-privacy settings (authenticated). |
| `/api/v1/security/password-reset-requests`, `/api/v1/security/password-reset` | Public password-reset request and completion (signed-out flow, no access token required). |
| `/api/v1/security` | Change password; MFA state/setup/enable/disable/backup codes and security audit logs (authenticated). |
| `/api/v1/kyc` | List/get/create KYC profiles, generate verification session, refresh status (authenticated). |
| `/api/v1/kyc/webhooks/shufti` | Public Shufti callback, signature-verified before applying review data. |
| `/api/v1/admin/kyc` | KYC analytics, queue by status, detail, in-review/approve/reject (`SYSTEM_ADMIN` or `CS_ADMIN`). |
| `/api/v1/consents` | Consent versions, current consents, agree terms/privacy, marketing preference (authenticated). |
| `/api/v1/legal-documents` | Public reads by type/locale; update requires `SYSTEM_ADMIN`. |
| `/api/v1/agent-identities` | Create/list/get agents, permissions, suspend/resume, audit logs, revoke (authenticated owner). |
| `/api/v1/feedbacks` | Submit feedback; list own feedback (authenticated). |
| `/api/v1/admin/feedbacks` | Feedback analytics, queue, detail, reply, status changes (`SYSTEM_ADMIN` or `CS_ADMIN`). |
| `/api/v1/admin/users` | User analytics/list/detail and status/unlock (`SYSTEM_ADMIN` or `CS_ADMIN`); updating or removing roles requires `SYSTEM_ADMIN`. |
| `/api/v1/media/upload-signatures` | Signed Cloudinary upload parameters for avatar and return evidence (authenticated). |
| `/internal/rpc/identity/**` | Internal contract RPC for other services; blocked from outside by the gateway. |

## Data and messaging

Flyway migrations in `src/main/resources/db` (`V1.0` base schema, `V1.1` legal documents, `V1.2` refund policy wording, `V1.3` account deletion re-drive columns/index) create tables for users/roles, sessions/social links, KYC profiles/documents, backup codes, security audits, consents, agent identities, preferences, feedback, legal documents, geography, addresses, deletion/export requests, and statuses. Demo datasets live in `src/main/resources/db-demo` and are not loaded by default Flyway locations (`classpath:db`); the local workspace seed script applies them with `psql`.

Domain events published to Kafka through the outbox: `PasswordResetRequestedIntegrationEvent`, `PasswordChangedIntegrationEvent`, `EmailChangedIntegrationEvent`, `PhoneChangedIntegrationEvent`, and `AccountDeletedIntegrationEvent`. The outbox publisher is enabled when `SPRING_KAFKA_BOOTSTRAP_SERVERS` is configured (local Compose and Kubernetes set `kafka:9092`; Kubernetes also enables the outbox poll settings).

## Background jobs

Scheduled jobs use ShedLock so only one instance runs each task; `shared-messaging` provides `@EnableSchedulerLock`, the JDBC `LockProvider`, and the `shedlock` table migration through the shared Flyway location:

| Job | Schedule | Purpose |
| --- | --- | --- |
| Data export processing | Fixed delay, default `5000ms`, batch `10` | Claim pending export requests and build/complete or fail payloads. |
| Account deletion completion | Cron `0 23 3 * * *` (03:23 daily) | Complete due deletion requests in batches; tombstone user, delete personal/KYC data and blobs, revoke sessions, publish deletion events. |
| Account deletion re-drive | Fixed delay, default `600000ms` (10 min), initial delay `120000ms` | Re-publish `AccountDeleted` with a fresh event id for completed deletions within a 7-day retention window (cadence: every 10 min during the first hour, hourly up to 24h, every 6h afterwards); updates `last_redrive_at`/`redrive_count` only on successful publish so failures are retried by the next sweep. |
| Auth session cleanup | Cron `0 17 3 * * *` (03:17 daily) | Purge sessions idle beyond the retention period (default 90 days). |
| Legacy KYC cleanup | Cron configurable, default `0 41 3 * * *` (03:41 daily) | Remove leftover KYC blobs/rows for already-deleted accounts. |

## Configuration

Secrets are supplied through environment variables (local `envs/identity.env`; Kubernetes `aionn-runtime` plus `aionn-db-identity` for DB credentials). Never commit real values.

| Variable | Default | Purpose |
| --- | --- | --- |
| `SERVER_PORT` | `8081` | HTTP port. |
| `POSTGRES_HOST`, `POSTGRES_LOCAL_PORT`, `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` | `localhost`, `5432`, `aionn_identity`, `postgres`, `postgres` | Identity database connection. |
| `DB_POOL_MAX_SIZE`, `DB_POOL_MIN_IDLE` | `10`, `2` | Hikari pool bounds. |
| `REDIS_HOST`, `REDIS_LOCAL_PORT`, `REDIS_PASSWORD` | `localhost`, `6379`, empty | Redis connection. |
| `SPRING_KAFKA_BOOTSTRAP_SERVERS` | unset | Kafka bootstrap servers; enables outbox publishing when set. |
| `EUREKA_CLIENT_ENABLED`, `EUREKA_URL` | `true`, `http://localhost:8761/eureka/` | Eureka discovery in local Compose; Kubernetes disables it and uses Service DNS. |
| `IDENTITY_JWT_SECRET`, `IDENTITY_JWT_ISSUER`, `IDENTITY_JWT_ACCESS_TOKEN_EXPIRY_MINUTES` | empty (required), `aionn-identity`, `15` | Access-token signing key, issuer, lifetime. |
| `IDENTITY_MFA_ENCRYPTION_KEY`, `IDENTITY_MFA_ISSUER` | empty (required), `Aionn` | TOTP secret encryption key and issuer label. |
| `IDENTITY_AUTH_MAX_FAILED_LOGIN_ATTEMPTS`, `IDENTITY_AUTH_LOCKOUT_MINUTES` | `5`, `15` | Login lockout policy. |
| `IDENTITY_AUTH_SESSION_EXPIRES_DAYS`, `IDENTITY_AUTH_SESSION_RETENTION_DAYS` | `30`, `90` | Session lifetime and cleanup retention. |
| `IDENTITY_AUTH_COOKIE_SECURE`, `IDENTITY_AUTH_COOKIE_SAME_SITE` | `true`, `Lax` | Auth cookie attributes (local Compose sets secure to `false`). |
| `IDENTITY_AUTH_GOOGLE_PROVIDER`, `IDENTITY_AUTH_GOOGLE_CLIENT_ID`, `IDENTITY_AUTH_GOOGLE_TOKEN_INFO_URL` | `remote`, empty, Google tokeninfo URL | Google social-login verification. |
| `CAPTCHA_PROVIDER`, `CAPTCHA_GOOGLE_SITE_KEY`, `CAPTCHA_GOOGLE_SECRET_KEY`, `CAPTCHA_EXPECTED_TOKEN` | `google`, empty, empty, empty | Registration CAPTCHA; `expected-token` is used with `mock` provider. |
| `IDENTITY_REGISTRATION_EXPOSE_OTP` | `false` (local Compose `true`) | Return OTP in registration response for local testing only. |
| `IDENTITY_KYC_PROVIDER`, `IDENTITY_KYC_SHUFTI_CLIENT_ID`, `IDENTITY_KYC_SHUFTI_SECRET_KEY`, `IDENTITY_KYC_SHUFTI_CALLBACK_URL`, `IDENTITY_KYC_SHUFTI_SANDBOX` | `shufti`, empty, empty, `http://localhost:8080/api/v1/kyc/webhooks/shufti`, `true` | Shufti KYC integration. Set `IDENTITY_KYC_SHUFTI_CALLBACK_URL` to an externally reachable URL of this service's webhook endpoint (port `8081` directly or through the gateway); the localhost default is not reachable by Shufti. |
| `CLOUDINARY_CLOUD_NAME`, `CLOUDINARY_API_KEY`, `CLOUDINARY_API_SECRET`, `CLOUDINARY_AVATAR_FOLDER`, `CLOUDINARY_KYC_FOLDER` | empty, empty, empty, `identity/avatars`, `identity/kyc` | Cloudinary media integration. |
| `IDENTITY_ACCOUNT_DELETION_GRACE_DAYS`, `IDENTITY_ACCOUNT_OTP_EXPIRY_SECONDS` | `30`, `300` | Account deletion grace period and account OTP lifetime. |
| `IDENTITY_ACCOUNT_DELETION_REDRIVE_INTERVAL_MS`, `IDENTITY_ACCOUNT_DELETION_REDRIVE_INITIAL_DELAY_MS` | `600000`, `120000` | Account deletion re-drive sweep cadence and initial delay (milliseconds). |
| `BOOTSTRAP_ADMIN_EMAIL`, `BOOTSTRAP_ADMIN_PASSWORD`, `BOOTSTRAP_ADMIN_USERNAME`, `BOOTSTRAP_ADMIN_DISPLAY_NAME` | empty, empty, `sys_admin`, `System Administrator` | Initial `SYSTEM_ADMIN` bootstrap, active only with Spring profile `prod`. |
| `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT`, `OTEL_TRACES_SAMPLER_PROBABILITY` | `http://localhost:4318/v1/traces`, `1.0` | OpenTelemetry trace export. |

Startup checks fail fast if `IDENTITY_JWT_SECRET` or `IDENTITY_MFA_ENCRYPTION_KEY` is missing; with the `prod` profile they must meet minimum lengths and must not use the development MFA default.

## Development

Requires Java 21 and a working Docker-compatible container runtime (Testcontainers starts PostgreSQL and Redis for the full Spring context smoke test). Tests use JUnit 5, Spring web slices, ArchUnit, and Testcontainers. The build resolves `com.aionn.platform:shared-*` artifacts from GitHub Packages or `mavenLocal`; set `GITHUB_ACTOR` and `GITHUB_TOKEN` (or Gradle properties `gpr.user`/`gpr.key`) before building a clean checkout, or install the shared artifacts to `mavenLocal`.

With the default providers, startup configuration validation (`IdentityProviderConfigurationValidator`) also requires non-empty `CLOUDINARY_CLOUD_NAME`/`CLOUDINARY_API_KEY`/`CLOUDINARY_API_SECRET`, `IDENTITY_KYC_SHUFTI_CLIENT_ID`/`IDENTITY_KYC_SHUFTI_SECRET_KEY`/`IDENTITY_KYC_SHUFTI_CALLBACK_URL`, `IDENTITY_AUTH_GOOGLE_CLIENT_ID`, and `CAPTCHA_GOOGLE_SECRET_KEY`, plus `IDENTITY_JWT_SECRET` and `IDENTITY_MFA_ENCRYPTION_KEY`. The workspace Compose setup supplies local placeholder values through `envs/identity.env`.

```bash
chmod +x ./gradlew
./gradlew test
./gradlew bootRun
./gradlew bootJar
```

Build and run the container image (the Dockerfile copies the already-built boot jar). The example joins the workspace Compose network `aionn_default` (project name `aionn`) so `postgres-identity`, `redis`, `aionn-discovery`, and `kafka` resolve; start those Compose services first and replace the placeholder values with your local secrets:

```bash
chmod +x ./gradlew
export POSTGRES_PASSWORD='change-me'
export REDIS_PASSWORD='redis'
./gradlew bootJar
docker build -t aionn-identity-service .
docker run --rm -p 8081:8081 --network aionn_default \
  -e POSTGRES_HOST=postgres-identity \
  -e POSTGRES_USER=aionn_identity_app \
  -e POSTGRES_PASSWORD="$POSTGRES_PASSWORD" \
  -e REDIS_HOST=redis \
  -e REDIS_PASSWORD="$REDIS_PASSWORD" \
  -e EUREKA_URL=http://aionn-discovery:8761/eureka/ \
  -e SPRING_KAFKA_BOOTSTRAP_SERVERS=kafka:9092 \
  -e IDENTITY_JWT_SECRET='local-jwt-secret-change-me-32bytes!' \
  -e IDENTITY_MFA_ENCRYPTION_KEY='local-mfa-key-change-me-32chars' \
  -e CLOUDINARY_CLOUD_NAME=local-cloud \
  -e CLOUDINARY_API_KEY=local-key \
  -e CLOUDINARY_API_SECRET=local-secret \
  -e IDENTITY_AUTH_GOOGLE_CLIENT_ID=local-google-client \
  -e CAPTCHA_GOOGLE_SECRET_KEY=local-captcha-secret \
  -e IDENTITY_KYC_SHUFTI_CLIENT_ID=local-client \
  -e IDENTITY_KYC_SHUFTI_SECRET_KEY=local-secret \
  -e IDENTITY_KYC_SHUFTI_CALLBACK_URL=http://localhost/kyc/callback \
  aionn-identity-service
```

In the workspace Docker Compose stack, start it with `infra/scripts/start-local.ps1`; the service connects to `postgres-identity`, Redis, Eureka, and Kafka, and reads optional overrides from `envs/identity.env`. Local demo users/agents can be seeded with `infra/scripts/seed-demo.ps1` (includes `buyer_001@example.test` and the local UCP agent key). In Kubernetes, `aionn-infra` runs `aionn-identity-service` as one Deployment with startup/readiness/liveness probes on `/actuator/health*`, and deploys updated images through the manual `Deploy Service` workflow with Git reference `main`.
