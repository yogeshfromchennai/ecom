# Design: REQ-001 KAN-10: Create auth-service with register, login and JWT issuing

<!-- Format: short. Keep this document under 1,000 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

Status: approved · Spec: specs/REQ-001.md · Size: M

<!--
The design pack for one work item. This file is the overview and the decision; each workstream that applies has
its own file next to it, written by its own agent. Size S: this file only, one line per section, the rest "n/a".
Only the design-architect edits this file, except "Decision" (the engine).
-->

## Workstreams
<!-- Which design files this item needs. The architect ticks them; the orchestrator dispatches only those. -->
- [x] data.md: database and data design
- [x] api.md: API and integration design
- [ ] ux.md: UI/UX design (n/a: API only; the `frontend/nginx.conf` route is gateway config, owned by operations.md)
- [x] operations.md: deployment, observability, scaling, recovery
- [x] lld.md: detailed technical design and test design
- [x] security.md: threat model and security design

## Context
- Services: `product-service`, `cart-service`, `order-service`; each a standalone Spring Boot 3.3.5 / Java 21 module, listed in root `pom.xml`, multi-stage `Dockerfile` (`cart-service/Dockerfile`), `finalName app`, actuator probes.
- Pattern to follow: single `@RestController` with records, `StringRedisTemplate`, `application.properties` with `${ENV:default}` (`cart-service/src/main/...`). No tests exist in any module yet.
- Gateway: `frontend/nginx.conf` rewrites `/api/<svc>` to the Service (strip `/api`).
- Datastore: one `redis:7-alpine` Deployment in `k8s/shopkube.yaml`, no volume, no password (spec R1, section 6). Keys `cart:<user>`.
- Build/deploy: `deploy.ps1` and `.github/workflows/ci-cd.yml` loop over a fixed service list; CI `backend` job runs `mvn verify` at root.
- Spec constraints: BR-1..BR-7, AC-1..AC-18, NFRs (p95 < 500 ms, 1 KB body, 2 s Redis timeout, 1 replica), Q1 Redis, Q4 HS256.
- Overlap: REQ-004 also lists the k8s manifests, Secret, nginx route and CI e2e. This design delivers manifests, Secret template, nginx route and `deploy.ps1` (needed for AC-15, AC-16); REQ-004 keeps CI e2e, GHCR publish and mounting the key into cart/order.
- `docs/architecture/overview.md` was empty; filled with the current system and marked changes.

## Options
### Option A: Shared Redis, made durable and password-protected
- How it works: auth-service stores `auth:user:<username>` JSON via `SET NX` in the existing Redis; Redis gets AOF + PVC + `requirepass` from a Secret; cart-service adds `REDIS_PASSWORD`.
- Pros: no new datastore; atomic create (AC-18); matches Q1 and cart-service pattern.
- Cons: touches cart-service config; cart and auth share one Redis failure domain.
- Effort: M (about 3-4 days incl. tests).

### Option B: Dedicated Redis for auth
- How it works: same code as A, but a new `auth-redis` Deployment with its own PVC and password.
- Pros: cart-service untouched; isolation of user data and load.
- Cons: one more pod/PVC; still Redis as system of record.
- Effort: M (A plus about half a day of manifests).

### Option C: PostgreSQL with Spring Data JPA + Flyway
- How it works: new Postgres Deployment + PVC; `users` table with unique `username`; H2/Testcontainers for tests.
- Pros: proper system of record; unique constraint; aligns with REQ-005.
- Cons: new database ahead of REQ-005; more manifests, migrations and test setup.
- Effort: M-L (about 5-6 days).

## Recommendation
Option A. It meets AC-15 and AC-18 with the fewest moving parts, keeps to Q1, and closes the open-Redis hole for both services at once. If the gate prefers isolation over touching cart-service, Option B is the same code with one extra manifest; Option C is better decided together with REQ-005 (ADR-0002 follow-up).

## High-level design
- **auth-service** (new module, backend component): `AuthController` (`/auth/register`, `/auth/login`, `/auth/me`), `UserService` (validation BR-1/BR-2, BCrypt, seed), `UserStore` (Redis), `TokenService` (Nimbus HS256 encode/decode), Spring Security filter chain (stateless; `/auth/me` requires a bearer token), `AdminSeeder` (`ApplicationRunner`), startup key check (AC-13).
- **Redis**: adds AOF, PVC, password (ADR-0002).
- **nginx** (frontend component, config only): `location /api/auth` like the others.
- **cart-service**: one property `spring.data.redis.password=${REDIS_PASSWORD:}`; no code change.
- Unchanged: product-service, order-service, Angular app.

```mermaid
flowchart LR
  C[Client] -->|/api/auth/*| N[nginx gateway]
  N -->|/auth/*| A[auth-service]
  A -->|SET NX / GET auth:user:*| R[(Redis + AOF/PVC, password)]
  S[[Secret auth-secrets]] -.->|JWT_SECRET, ADMIN_*| A
  S2[[Secret redis-auth]] -.->|REDIS_PASSWORD| A & R & CS[cart-service]
  CS --> R
```

Field-level data: data.md. Contracts and errors: api.md. Classes and tests: lld.md. Manifests and runbook: operations.md. Threats: security.md.

### Technology choices
| Choice | Why | Licence | Alternatives |
| --- | --- | --- | --- |
| `spring-boot-starter-security` (BCrypt) | Spec mandates Spring Security and BCrypt | Apache 2.0 | Argon2 (spec fixes BCrypt) |
| `spring-boot-starter-oauth2-resource-server` (Nimbus JOSE + JWT) | JWT encode/decode in Boot BOM; reused by REQ-002 (ADR-0001) | Apache 2.0 | jjwt, java-jwt |
| `spring-boot-starter-validation` | BR-1/BR-2 request validation | Apache 2.0 | hand-written checks |
| `spring-boot-starter-data-redis` | Already used by cart-service | Apache 2.0 | n/a |
| Testcontainers Redis (test scope, optional) | AC-12, AC-15, AC-18 integration test; CI runner has Docker | MIT | embedded-redis (unmaintained) |

All maintained and in the Spring Boot 3.3.5 BOM except Testcontainers (BOM-managed version).

### Architecture decisions
- ADR-0001: Issue HS256 JWTs from auth-service with a Secret-held shared key and Spring Security Nimbus (proposed)
- ADR-0002: Store auth users in the shared Redis with AOF persistence, a PVC and password auth (proposed)

## Migration, rollout and compatibility
- Data migration: none; new keys. Switching Redis to AOF + PVC restarts it once and drops current carts (they are already lost on any restart today; accepted).
- Backward compatibility: new endpoints only; cart/order APIs unchanged. cart-service with empty `REDIS_PASSWORD` default still works locally.
- Rollout: create Secrets (`kubectl create secret`), then `deploy.ps1`; Redis password and cart-service change ship together.
- Rollback: `kubectl delete` auth-service, revert manifest/nginx/cart property; `auth:user:*` keys can be left or deleted.

## Cost and capacity
- No paid services. New: one pod (100m CPU / 256-512 Mi like others) and one 1 Gi PVC.
- 10,000 users at ~200 B each ≈ 2 MB in Redis; raise Redis limit from 128 Mi only if cart growth needs it.
- BCrypt cost 10 ≈ 60-100 ms per hash; 10 req/s fits one pod (NFR).

## Traceability
| AC | Component / endpoint / screen | Design file |
| --- | --- | --- |
| AC-1, AC-3, AC-4, AC-5 | `POST /auth/register`, `UserService` validation | api.md, lld.md |
| AC-2 | `POST /auth/login`, `TokenService` | api.md, lld.md |
| AC-6, AC-7 | login with dummy-hash compare | api.md, security.md |
| AC-8, AC-9 | BCrypt, logging rules, DTOs without hash | security.md, lld.md |
| AC-10, AC-11 | `GET /auth/me`, security filter chain | api.md, security.md |
| AC-12, AC-14 | `AdminSeeder` (`SET NX`) | lld.md, data.md |
| AC-13 | startup key check | lld.md, operations.md |
| AC-15 | Redis AOF + PVC | data.md, operations.md |
| AC-16 | `frontend/nginx.conf` `/api/auth` | operations.md |
| AC-17 | root `pom.xml`, Dockerfile, CI `backend` | operations.md, lld.md |
| AC-18 | `SET auth:user:<name> NX` | data.md, lld.md |

## Risks
| Risk | Likelihood | Impact | Mitigation |
| --- | --- | --- | --- |
| Redis password breaks cart-service if Secret missing | medium | high | Ship together; empty default; runbook in operations.md |
| Shared HS256 key leaks from a verifier (REQ-002) | low | high | ADR-0001 follow-up to RS256; Secret-only, 32-byte min |
| No in-service rate limiting (R3) | high | low | nginx `limit_req` 5 r/s per client IP per nginx replica, burst 10 (gateway-level, SEC-1); BCrypt cost. Residual: low for single-IP guessing; direct pod calls and distributed guessing remain limited only by BCrypt cost |
| Scope overlap with REQ-004 | medium | low | Split stated in Context; gate confirms |
| PVC on minikube lost with cluster delete | medium | low | Accepted for local; documented |

## Decision
Approved by yogeshfromchennai on 2026-12-11 12:58.
