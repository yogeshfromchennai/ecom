# Verification: REQ-001 KAN-10 auth-service (integrated build)

Date 2026-12-14 · Branch `sdlc/REQ-001` at `ad4f617` (T20 code at `6670931`) · Verifier: integration verifier

**Verdict: FAIL (incomplete).** No product defect was reproduced in the checks that could run. 4 of 18 ACs were verified end to end, 3 partly, and 11 could not be run here because no Redis and no Docker daemon are available (see Problems). The frontend could not be checked from this shell.

## Checks

| Check | How (command) | Expected | Actual | Result |
| --- | --- | --- | --- | --- |
| 1a Backend tests | `./mvnw.cmd -B -ntp -q test` | all pass | 243 tests in 22 classes: 238 pass, 0 fail, 5 skipped (`RedisIntegrationTest`, "Docker is not available") | PASS (5 skipped) |
| 1b Backend build | `./mvnw.cmd -B -ntp -q -DskipTests package` | exit 0 | exit 0; `target/` already existed, so not a clean-machine build | PASS |
| 1c Frontend install | `npm install --no-audit --no-fund` in `frontend/` | installed | Shell cannot change into `frontend/`; at repo root npm fails with ENOENT; `npm --prefix` was refused for approval. `node_modules` exists | BLOCKED |
| 1d Frontend typecheck, build, audit | `npx tsc --noEmit -p tsconfig.app.json`, `npx ng build --configuration production`, `npm audit --audit-level=high --omit=dev` | pass | Not re-run (same shell block). `checks.md` records all three passing at `6670931` | BLOCKED (prior evidence only) |
| 1e Docker image | `docker build auth-service` | builds | Docker Desktop installed, daemon not running; `docker` is not an allowed command | BLOCKED |
| 2a Migrations | n/a: no schema (`data.md` Migrations) | | | N/A |
| 2b Redis and PVC config | Read `k8s/shopkube.yaml` | AOF everysec, PVC 1Gi RWO, Recreate, password from file, `maxmemory 64mb` noeviction | Matches. Not applied to a cluster | PASS (static) |
| 2c Settings documented | Read `auth-service/.env.example` against the `operations.md` table | 8 settings with defaults | All 8 present (`JWT_SECRET`, `ADMIN_*`, `REDIS_HOST`, `REDIS_PASSWORD`, `REDIS_TIMEOUT_MS`, `JWT_TTL_SECONDS`, `BCRYPT_COST`) | PASS |
| 2d No real secrets | Grep repo for `JWT_SECRET`, `ADMIN_PASSWORD`, `REDIS_PASSWORD` assignments; check `.gitignore` | none committed; `.env` ignored | Only placeholders and test fixtures. `.env`, `.env.*` ignored (`!.env.example` kept) | PASS |
| 3a Environment up | `sdlc env up dev-verify --port 8090` | service answers | NOT RUN. The configured backend run command is `deploy.ps1`, which starts minikube and applies manifests to shared cluster `shopkube`; no `deploy_test` is set. `sdlc env list`: none up, so nothing to take down | BLOCKED (deliberate) |
| 3b Run the module | `./mvnw.cmd -B -ntp -f auth-service/pom.xml spring-boot:run -Dspring-boot.run.arguments="--server.port=8090 --auth.jwt.secret=<throwaway 32+ bytes> --auth.admin.username=<throwaway> --auth.admin.password=<throwaway BR-2>"` (background, 15 min cap) | UP | `GET /actuator/health/readiness` and `/liveness` return `{"status":"UP"}` (200). Redis absent: seed logs `admin_seed` `failed`, startup continues | PASS (no Redis) |
| 4a Paths and methods | `curl -X GET .../auth/register`; `curl -X POST .../auth/nothere` | 405; 404 | 405 `Method not allowed`; 404 `Not found` | PASS |
| 4b Error shape and status codes | Sections 5 and 7 below | api.md error table | 400, 401 (+`WWW-Authenticate: Bearer`), 404, 405, 413, 415, 503 all match the exact strings. 201 and 200 bodies not checked (need Redis) | PASS (partial) |
| 4c OpenAPI | n/a: no generated schema (api.md, no `openapi.yaml`) | | | N/A |
| 5 Developer tests (ACs) | Per-AC table below | | | see below |
| 6 Frontend smoke | n/a for UI ACs (no screens, spec section 4). `Grep` of `frontend/src` for `api/auth` finds no calls. Playwright not run: frontend not served | | | BLOCKED (smoke); no screenshots |
| 7a Redis unreachable, timeout | Second instance on `:8092` with `--spring.data.redis.host=10.255.255.1`; `curl -X POST .../auth/register` then `.../auth/login` with `-w "%{time_total}"` | 503 `Service unavailable` after about 2 s | Register 503 in 2.14 s (first call 3.0 s with warm-up); login 503 in 2.04 s | PASS |
| 7b Redis refused | `curl -X POST http://localhost:8090/auth/register` (no Redis on 6379) | 503 | 503 `Service unavailable` | PASS |
| 7c Signing key refusal | Start with `--auth.jwt.secret=shortkey`; and with 40 zeros (placeholder) | refuse to start, key not printed | Refused: `JWT_SECRET must be set and at least 32 bytes`; placeholder: `JWT_SECRET must not be a placeholder value`. Key not in output (AC-13) | PASS |
| 7d Weak admin password | Start with `--auth.admin.password=weak` | startup fails (AC-14) | Refused: `InvalidPasswordException`, WARN `admin_seed` `failed` | PASS |
| 7e Log hygiene | Grep the `:8090` run log for the test password, the admin password, the signing key, `$2a$`, `Authorization` | no matches | No matches. Audit lines carry `usernameHash` and `requestId` only | PASS |
| 7f Actuator exposure | `curl .../actuator/env`; `curl .../actuator/metrics` | `env` hidden; `metrics` lists `auth.*` | `env` 404; `metrics` 200 with `auth.register`, `auth.login`, `auth.me.rejected`, `auth.bcrypt`, `auth.store.errors` | PASS |
| 7g nginx route `/api/auth` | Read `frontend/nginx.conf`; `Dockerfile` copies it to `conf.d/default.conf` | rewrite `/api/auth/` to `/auth/`, cap 1k, `limit_req` on login and register | Matches OPS-3 and SEC-1. Runtime not run (no cluster) | PASS (static); runtime BLOCKED |
| 7h Clean shutdown | Background runs are not killed by this shell; the harness stops them when the agent finishes | no leftover processes | Two runs (`:8090`, `:8092`) still up at finish. No temp DB or repo files written | see note |

Note: no `sdlc env down` was needed (nothing was started through `sdlc env up`).

## Per-AC results

| AC | Result | How verified (command or test) |
| --- | --- | --- |
| AC-1 Register main path | NOT RUN end to end | 201 needs Redis. Validation reaches store (503). Unit and web: `RegisterContractTest.ac1_*` pass |
| AC-2 Register then login | NOT RUN end to end | Needs Redis. `LoginContractTest.ac2_*`, `TokenServiceTest.ac2_*` pass |
| AC-3 Duplicate username | NOT RUN end to end | Needs Redis. `RegisterContractTest.ac3_*` pass (in-memory store) |
| AC-4 Weak password | PASS end to end | `{"username":"alice","password":"allletters"}`, `"Pass1"`, and a 73-char value: 400 exact message. 8-char and 72-char values pass validation (503 with no Redis) |
| AC-5 Invalid username | PASS end to end | `"ab"`, `"bad name!"`, 33 chars, `""`, missing username: 400 exact message. Missing password: 400 password message. No body, malformed JSON, numeric username: 400 `Invalid request` |
| AC-6 Wrong password | NOT RUN end to end | Needs Redis. Malformed-username login gives the exact 401 (`A!`). `LoginContractTest.ac6_*` pass |
| AC-7 Unknown username | NOT RUN end to end | Unknown user gives 503 with no Redis. `LoginContractTest.ac7_*` pass (byte-identical 401) |
| AC-8 Passwords never exposed | PARTIAL | Log scan of the `:8090` run after register, login and me attempts: no password, hash, token, key or admin password. `NoSecretsExposedTest` passes. Success bodies not seen |
| AC-9 Stored hash | NOT RUN end to end | Stored value not readable without Redis. `PasswordHasherTest`, `UserServiceTest.ac9_*` pass |
| AC-10 Current user | NOT RUN end to end | A valid token needs a login. `MeContractTest.ac10_*` pass |
| AC-11 Bad token on me | PASS end to end (3 of 5 cases) | No header, `not.a.jwt`, `alg=none` token: 401 `Unauthorized` with `WWW-Authenticate: Bearer`. Wrong key and expired: `MeContractTest.ac11_*` pass |
| AC-12 ADMIN seed | NOT RUN end to end | Seed needs Redis; restart test is `RedisIntegrationTest.ac12_*`, skipped. Unit: `UserServiceTest.ac12_*`, `StartupConfigTest.ac12_*` pass |
| AC-13 Missing signing key | PASS end to end (short and placeholder keys) | Refused with clear message, key not printed. Unset key: `StartupConfigTest.ac13_unset_*` passes |
| AC-14 Missing admin credentials | PARTIAL | Weak admin password: startup fails. Redis down at boot: startup continues with WARN. Missing admin start: `StartupConfigTest.ac14_missing_*` passes (unit only) |
| AC-15 Persistence | NOT RUN end to end | Needs Redis and a restart. `RedisIntegrationTest.ac15_*` skipped |
| AC-16 Routing | NOT RUN end to end | No nginx or cluster. Static match with OPS-3 (see 7g) |
| AC-17 Build | PARTIAL | Root aggregator lists `auth-service`; CI `ci-cd.yml` lists it in build and matrix; backend package and tests run. Docker image not built |
| AC-18 Concurrent duplicate | NOT RUN end to end | Real `SET NX` race needs Redis. In-memory 20-thread test passes; `RedisIntegrationTest.ac18_*` skipped |

Totals: 4 PASS end to end (AC-4, AC-5, AC-11, AC-13); 3 PARTIAL (AC-8, AC-14, AC-17); 11 NOT RUN (AC-1, 2, 3, 6, 7, 9, 10, 12, 15, 16, 18).

NFR: Redis timeout 2 s then 503 (7a) PASS. Body cap 1 KB: 1,100-byte body gives 413 `Request too large` PASS. Liveness and readiness UP PASS. Strict JSON types (numeric username) PASS.

## Problems found

Environment blockers (no product defect shown):
- AC-1, AC-2, AC-3, AC-6, AC-7, AC-9, AC-10, AC-12, AC-15, AC-18: not run end to end. Reproduce: start Docker Desktop and Redis (or point `REDIS_HOST` at one), run `./mvnw.cmd -B -ntp -f auth-service/pom.xml test -Dtest=RedisIntegrationTest`, then the register, login and me sequence in this file with the `:8090` run.
- AC-16: nginx route not run. Reproduce: `deploy.ps1` on minikube (Secrets per runbook), port-forward `frontend` 8081, `curl http://localhost:8081/api/auth/register`.
- AC-17: Docker image not built here. Reproduce: `docker build auth-service` (or `minikube image build -t shopkube/auth-service:1.0 ./auth-service`).
- Frontend (1c to 1e, 6): blocked in this shell. Reproduce: in `frontend/`, `npm install --no-audit --no-fund`, then the typecheck, build and audit commands.

Design or behaviour concerns (not reproduced live):
- AC-12: if Redis is unreachable at boot, the seed is skipped and no ADMIN exists until the next restart (api.md Integrations; WARN `admin_seed` `failed`). Reproduce: start with an unreachable `REDIS_HOST` and admin variables set, then make Redis reachable and log in as the admin: 401 until restart. Decision needed: accept or add a retry.
- AC-14: the missing-admin start is covered by unit tests only; no live run.

Documentation and process (non-AC):
- `docs/dev/REQ-001/handover.md` links `docs/rtm/REQ-001.md`, which does not exist. The "16/18 ACs have tests" claim has no matrix behind it. Reproduce: follow the link.
- `docs/design/REQ-001/operations.md` R5 says Redis memory over 80% of 128 Mi. The runbook and manifest use `maxmemory 64mb`. Reconcile the design.
- `docs/product/integrations.md` says nginx failure is 502; `api.md` says 502 or 504.
- `docs/architecture/overview.md` still marks auth-service and ADRs 0001-0002 as "proposed".
- `sdlc env up` backend run is `deploy.ps1` (cluster deploy). Add a `deploy_test` or a local run command so verification can run without touching a dev cluster.
- `checks.md` passes with 5 Redis integration tests skipped and does not say so. Add a note or make the skip a gate failure in CI.
- Deviation: `auth-service/pom.xml` uses Spring Boot 3.3.13; the design says 3.3.5 (SEC-11 patch bump). Record it in the design.
- Minor, not an AC: `location /api/auth/` does not match `/api/auth` without a trailing slash, so it falls to the SPA.
