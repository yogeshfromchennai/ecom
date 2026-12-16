# Architecture overview

<!-- Product-wide high-level design. The design-architect updates it when a work item changes the system;
people own it. Keep it current: it is what every new design starts from. -->

Current state after REQ-001 (2026-12-14). Data model: `docs/architecture/data-model.md`. Decisions: `docs/adr/`.

## System context
```mermaid
flowchart LR
  U[Shopper / Admin browser] -->|HTTP NodePort 30080| F[frontend: nginx + Angular]
  F -->|/api/products| P[product-service]
  F -->|/api/cart| C[cart-service]
  F -->|/api/orders| O[order-service]
  F -->|/api/auth| A[auth-service]
  C --> R[(Redis)]
  A --> R
  C --> P
  O --> C
  O --> P
```

## Containers and components
| Container | Responsibility | State | Replicas |
| --- | --- | --- | --- |
| frontend (nginx) | Serves Angular; gateway rewriting `/api/<svc>` to `/<svc>` (`frontend/nginx.conf`); rate-limits `/api/auth/login` and `/register`. Angular routes `/`, `/login`, `/register`; browser session and bearer interceptor (proposed in REQ-003, ADR-0005) | none (session in browser `sessionStorage`) | 2 |
| product-service | Catalogue and stock. Public `GET`; reserve only with order-service's `X-Service-Token` (proposed in REQ-002, ADR-0003) | in memory | 1 |
| cart-service | Carts, Redis hash `cart:<user>`; Redis password from Secret `redis-auth`. Verifies JWTs; `user` = token `sub`; `/cart/me` routes (proposed in REQ-002) | Redis | 2 |
| order-service | Checkout, calls cart and product. Verifies JWTs; `/orders/me` routes; forwards `Authorization` to cart; 2 s timeouts (proposed in REQ-002) | in memory | 1 |
| Redis | Cart keys `cart:*` and user keys `auth:user:*`; AOF `everysec` on PVC `redis-data` (1 Gi); `requirepass` from Secret `redis-auth`; `maxmemory 64mb`, `noeviction` | PVC | 1 |
| auth-service | Register, login, JWT issuing, `/auth/me`, admin seed | Redis | 1 |

### auth-service components (`auth-service/src/main/java/com/shopkube/auth/`)
| Component | Role |
| --- | --- |
| `web/AuthController` | `/auth/register`, `/auth/login`, `/auth/me` |
| `user/UserService` | Username and password rules (BR-1, BR-2), BCrypt, login, admin seed |
| `user/RedisUserStore` | `SET NX` create and `GET` read on `auth:user:<username>` |
| `token/JwtConfig`, `token/TokenService` | HS256 encoder and decoder; startup key check (AC-13) |
| `web/SecurityConfig`, `web/BodySizeLimitFilter`, `web/ApiExceptionHandler` | Stateless chain, 1 KB body cap, fixed error bodies |
| `user/AdminSeeder` | Seeds the optional ADMIN user at startup |
| `audit/AuthAudit` | JSON audit events and Micrometer counters |

## Technology stack
| Layer | Technology | Version | Notes |
| --- | --- | --- | --- |
| Backend | Java, Spring Boot | 21, 3.3.13 | One Maven module per service; root aggregator `pom.xml`. auth-service raised from 3.3.5 in REQ-001 (see Known gaps); cart, order and product still on 3.3.5, raised to 3.3.13 (proposed in REQ-002, SEC-9) |
| Security | Spring Security (stateless), BCrypt, Nimbus JOSE (HS256) | Boot BOM | ADR-0001; BCrypt cost 10-12 |
| Frontend | Angular 22 (standalone, signals), served by nginx | 22 | Upgraded from 18 in REQ-001 (T20). `@angular/router` added (proposed in REQ-003) |
| Frontend tests | Angular CLI `unit-test` builder, Vitest, jsdom | CLI-supported | `npx ng test --watch=false` in CI `frontend` job (proposed in REQ-003, ADR-0006) |
| Data | Redis | 7-alpine | ADR-0002 |
| Runtime | Kubernetes (minikube), namespace `shopkube` | | `k8s/shopkube.yaml`; NetworkPolicy `redis-allow-auth-cart` |
| Tests | JUnit 5, Spring Boot Test, MockMvc, Testcontainers (Redis) | Boot BOM | `auth-service/src/test`; UAT and load scripts in `auth-service/uat`, `auth-service/loadtest` |
| CI | GitHub Actions | | `.github/workflows/ci-cd.yml`; images to GHCR |

## Deployment
- Local: `deploy.ps1` checks that Secrets `redis-auth` and `auth-secrets` exist, builds five images inside minikube, applies `k8s/shopkube.yaml` and restarts every deployment. Secrets are created by the operator first (`docs/runbooks/auth-service.md`).
- CI: backend `mvn verify` for the aggregator (cart, product, order, auth); frontend production build; minikube deploy with throwaway Secrets and an end-to-end checkout plus register, login, `/me` and 401 checks; GHCR publish on `main` for all five images.

## Screens and routes
- (proposed in REQ-003) `/` shop (products public; cart and orders need a session), `/login` and `/register` (lazy, redirect to `/` when logged in). Header shows username and Logout, or Log in / Sign up. Return target `returnUrl` limited to known in-app paths.
- Gateway route: `/api/auth/` to `auth-service:8080` with a 1 KB body cap; `/api/auth/login` and `/api/auth/register` limited to 5 requests per second per client IP (burst 10, HTTP 429).

## Cross-cutting concepts
- Authentication and authorization: auth-service issues HS256 JWTs (`sub`, `roles`, 1 hour) with the key in Secret `auth-secrets` (ADR-0001). Only `/auth/me` requires a token. Other services do not verify tokens yet (REQ-002). Tokens cannot be revoked.
- (proposed in REQ-002) cart, order and product services verify tokens locally with a per-module copy of the `JwtConfig` rules (ADR-0004); everything except public product reads and probes is denied by default. `JWT_SECRET` is mounted in all four services. Secret `service-credentials` (order and product only) holds the reserve credential (ADR-0003).
- (proposed in REQ-003, ADR-0005) Browser: `AuthService` keeps token, username, expiresAt in memory and `sessionStorage`; an interceptor adds `Authorization: Bearer` only to same-origin `/api/` calls except login and register; a 401 ends the session and redirects to `/login`.
- Error handling: every auth-service error is `{"error": "<message>"}` with fixed text (`docs/api/README.md`). cart-service uses the same shape.
- Logging and audit: stdout JSON events `register`, `login`, `me_rejected`, `admin_seed`, `startup_refused`, `store_error`, with `usernameHash` (keyed HMAC) and `requestId`. Passwords, hashes, tokens and the key are never logged.
- Metrics: Micrometer `auth.register{outcome}`, `auth.login{outcome}`, `auth.me.rejected`, `auth.store.errors`, timer `auth.bcrypt`. Actuator exposes `health` and `metrics` only, cluster-internal. No Prometheus in the cluster yet.
- Configuration and secrets: `application.properties` with `${ENV:default}`; secrets only from Kubernetes Secrets. Settings: `README.md` (Configuration) and `auth-service/.env.example`.
- Testing: auth-service has unit, MockMvc and Redis integration tests. cart-service has a Redis password config test. product-service and order-service have no tests yet.

## Known gaps (accepted for REQ-001)
- Spring Boot 3.3.x is out of open-source support; the CVE scan could not run without an NVD key. Gap accepted in `specs/REQ-001.md` (Decisions, 2026-12-13 15:56). Upgrade is a follow-up.
- No rate limit inside auth-service (nginx only; spec Q6). Direct pod calls are limited only by BCrypt cost.
- Plain HTTP inside the cluster; TLS is a follow-up for ingress.
- Redis is one instance shared by cart and auth. It is not a system of record (no constraints beyond `SET NX`), and backups are manual.

## Architecture decisions
<!-- Index of docs/adr/: number, title, status. -->
| ADR | Title | Status |
| --- | --- | --- |
| 0001 | Issue HS256 JWTs from auth-service with a Secret-held shared key and Spring Security Nimbus | accepted (2026-12-11) |
| 0002 | Store auth users in the shared Redis with AOF persistence, a PVC and password auth | accepted (2026-12-11) |
| 0003 | Authenticate order-service to product-service reserve with a dedicated service credential | proposed (REQ-002) |
| 0004 | Package user JWT verification as a per-module copy in each resource service | accepted (2026-12-14) |
| 0005 | Hold the browser session as a bearer JWT in an Angular signals AuthService with sessionStorage and a same-origin interceptor | proposed (REQ-003) |
| 0006 | Use the Angular CLI unit-test builder with Vitest and jsdom for frontend tests | proposed (REQ-003) |
