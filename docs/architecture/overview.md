# Architecture overview

<!-- Product-wide high-level design. The design-architect updates it when a work item changes the system;
people own it. Keep it current: it is what every new design starts from. -->

Current state after REQ-002 (2026-12-16). Data model: `docs/architecture/data-model.md`. Decisions: `docs/adr/`. Frontend login is still missing until REQ-003 (spec Q1).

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
  C -->|GET /products/id| P
  O -->|Authorization forwarded| C
  O -->|X-Service-Token only| P
```

## Containers and components
| Container | Responsibility | State | Replicas |
| --- | --- | --- | --- |
| frontend (nginx) | Serves Angular; gateway rewriting `/api/<svc>` to `/<svc>` (`frontend/nginx.conf`); rate-limits `/api/auth/login` and `/register`; strips `X-Service-Token` on `/api/products` (SEC-6). Angular routes `/`, `/login`, `/register`; browser session and bearer interceptor (proposed in REQ-003, ADR-0005) | none (session in browser `sessionStorage`) | 2 |
| product-service | Public `GET /products` and `GET /products/{id}`, stock. Reserve needs the `SERVICE_RESERVE` authority: order-service's `X-Service-Token` (ADR-0003). Verifies user JWTs (ADR-0004); a user token on reserve gets 403 | in memory | 1 |
| cart-service | Carts in Redis hash `cart:<sub>`; `/cart/me` routes only; `user` = token `sub`. Verifies JWTs (ADR-0004). Calls product-service for prices | Redis | 2 |
| order-service | `/orders/me/checkout` and `/orders/me`. Forwards the shopper's `Authorization` to cart, sends only `X-Service-Token` to product; 2 s timeouts, no retry (ADR-0003, ADR-0004) | in memory | 1 |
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

### Resource services (cart, order, product; REQ-002)
Each has a `security/` package (JWT decoder and key rules, deny-by-default chain, JSON 401/403) and an `audit/` package, copied per module (ADR-0004).

## Data flows
- Browse: browser to nginx to product-service `GET /products` (no token).
- Shop: browser sends `Authorization: Bearer <token>`; cart and order check it locally and act on `sub` only.
- Checkout: order-service reads the cart with the shopper's token, reserves each item in product-service with `X-Service-Token` (first failure stops), records the order, then clears the cart (a failed clear is only logged). Sequence: `docs/design/REQ-002/lld.md`.

## Technology stack
| Layer | Technology | Version | Notes |
| --- | --- | --- | --- |
| Backend | Java, Spring Boot | 21, 3.3.13 | One Maven module per service; root aggregator `pom.xml`. auth-service raised from 3.3.5 in REQ-001; cart, order and product raised to 3.3.13 in REQ-002 (SEC-9). 3.3.x is out of OSS support (Known gaps) |
| Security | Spring Security (stateless), OAuth2 resource server, BCrypt, Nimbus JOSE (HS256) | Boot BOM | ADR-0001, ADR-0004; BCrypt cost 10-12 |
| Frontend | Angular 22 (standalone, signals), served by nginx | 22 | Upgraded from 18 in REQ-001 (T20). `@angular/router` added (proposed in REQ-003) |
| Frontend tests | Angular CLI `unit-test` builder, Vitest, jsdom | CLI-supported | `npx ng test --watch=false` in CI `frontend` job (proposed in REQ-003, ADR-0006) |
| Data | Redis | 7-alpine | ADR-0002 |
| Runtime | Kubernetes (minikube), namespace `shopkube` | | `k8s/shopkube.yaml`; NetworkPolicy `redis-allow-auth-cart`; cart, order, product and auth run as non-root UID 10001 |
| Tests | JUnit 5, Spring Boot Test, MockMvc, Testcontainers (Redis) | Boot BOM | `*/src/test` in each service; manual scripts: `auth-service/uat`, `auth-service/loadtest`, `order-service/loadtest` |
| CI | GitHub Actions | | `.github/workflows/ci-cd.yml`; images to GHCR |

## Deployment
- Local: `deploy.ps1` checks that Secrets `redis-auth`, `auth-secrets` and `service-credentials` exist with their keys (it never prints values), builds five images inside minikube, applies `k8s/shopkube.yaml` and restarts every deployment. Secrets are created by the operator first (`docs/runbooks/auth-service.md`, `docs/runbooks/cart-order-jwt.md`).
- CI: backend `mvn verify` for the aggregator (cart, product, order, auth); frontend production build; minikube deploy with throwaway Secrets (the reserve credential is random and masked) and `k8s/check-manifest.ps1` before deploy. The end-to-end run goes through `/api`: register, login, `me`, token checks on cart and orders (401 without a token), reserve 401 and 403, old routes 404, and a log scan for tokens and credentials. GHCR publish on `main` for all five images.

## Screens and routes
- REQ-002 changes no route. The Angular cart, checkout and orders stop working until REQ-003 (spec Q1, option a).
- (proposed in REQ-003) `/` shop (products public; cart and orders need a session), `/login` and `/register` (lazy, redirect to `/` when logged in). Header shows username and Logout, or Log in / Sign up. Return target `returnUrl` limited to known in-app paths.
- Gateway routes: `/api/auth/` to `auth-service:8080` with a 1 KB body cap; `/api/auth/login` and `/api/auth/register` limited to 5 requests per second per client IP (burst 10, HTTP 429). `/api/products` (strips `X-Service-Token`), `/api/cart` and `/api/orders` pass the `Authorization` header through.

## Cross-cutting concepts
- Authentication and authorization: auth-service issues HS256 JWTs (`sub`, `roles`, 1 hour) with the key in Secret `auth-secrets` (ADR-0001). cart, order and product verify tokens locally with a per-module copy of the rules (ADR-0004); the token `sub` is the only owner key. Everything except public product reads and health probes is denied without a valid token. Reserve needs the service credential, held only by order-service and product-service (Secret `service-credentials`, ADR-0003). Tokens cannot be revoked.
- Error handling: every service error is `{"error": "<message>"}` with fixed text (`docs/api/openapi.yaml`). 401 carries `WWW-Authenticate: Bearer`. Downstream error bodies are not passed on for 401, 403 or 5xx.
- Logging and audit: stdout JSON lines with `event`, `outcome` and `requestId` (cart, order and product accept a safe `X-Request-Id` or generate one; order forwards it to its downstream calls). Events: `auth_rejected`, `startup_refused`, `reserve_denied` (product), `checkout` with an outcome (order), `cart_clear_failed` (order), and one route line per request with no user or token (`request` in cart-service, `route` in order and product). Auth also writes `register`, `login`, `me_rejected`, `admin_seed` and `store_error`, with `usernameHash` (keyed HMAC). Tokens, `Authorization` values, keys, credentials and raw usernames are never logged.
- Metrics: auth-service has Micrometer counters (`auth.register{outcome}`, `auth.login{outcome}`, `auth.me.rejected`, `auth.store.errors`, timer `auth.bcrypt`) and exposes `health` and `metrics`, cluster-internal. cart, order and product expose health only (BR-3). No Prometheus in the cluster yet.
- Configuration and secrets: `application.properties` with `${ENV:default}`; secrets only from Kubernetes Secrets. Settings: `README.md` ("Configure") and each service's `.env.example`. The frontend has no runtime settings (no `VITE_*` or public variables); its routes are in `frontend/nginx.conf` and `frontend/proxy.conf.js`.
- Testing: auth-service has unit, MockMvc and Redis integration tests. cart, order and product have MockMvc tests with the same token-case table, startup key tests, and stubbed downstreams for order (REQ-002). CI checks the shop through `/api`. Load test: `order-service/loadtest` (manual, not in CI).

## Known gaps
- Spring Boot 3.3.x is out of open-source support in all four services. Gap accepted in `specs/REQ-001.md`; REQ-002 stays on 3.3.x (`docs/design/REQ-002/README.md`). Upgrade is a follow-up.
- CVE scan not run for cart, order and product (REL-2, risk RK-3; `.sdlc/reviews/REQ-002-cve.md`). The versions are recorded, with no findings either way. Risk RK-3 accepted by the repo owner in `specs/REQ-002.md` Decisions (2026-12-16 10:28).
- Any holder of `JWT_SECRET` can mint any user's token. The key now reaches four services (auth, cart, order, product), which meets ADR-0001's follow-up trigger (spec R2). Accepted for the local demo only; RS256 with JWKS before real data or non-local use.
- The reserve credential is static and travels over plain HTTP. Anyone who can read Secrets in `shopkube`, or sniff in-cluster traffic, can reserve (ADR-0003).
- Shop APIs have no rate or body-size limits; only the auth credential endpoints are limited, at nginx (accepted, spec section 6).
- A checkout that fails after some reservations keeps the stock reserved (K1). A failed cart clear after an order lets the shopper check out twice (runbook R9).
- Orders and stock are in memory: lost on restart of order-service and product-service.
- Plain HTTP inside the cluster; TLS is a follow-up for ingress.
- Redis is one instance shared by cart and auth. It is not a system of record, and backups are manual.
- No alert manager and no dashboards: logs are checked by hand (runbook).

## Architecture decisions
<!-- Index of docs/adr/: number, title, status. -->
| ADR | Title | Status |
| --- | --- | --- |
| 0001 | Issue HS256 JWTs from auth-service with a Secret-held shared key and Spring Security Nimbus | accepted (2026-12-11); consequences updated 2026-12-16 |
| 0002 | Store auth users in the shared Redis with AOF persistence, a PVC and password auth | accepted (2026-12-11) |
| 0003 | Authenticate order-service to product-service reserve with a dedicated service credential | accepted (2026-12-14) |
| 0004 | Package user JWT verification as a per-module copy in each resource service | accepted (2026-12-14) |
| 0005 | Hold the browser session as a bearer JWT in an Angular signals AuthService with sessionStorage and a same-origin interceptor | proposed (REQ-003) |
| 0006 | Use the Angular CLI unit-test builder with Vitest and jsdom for frontend tests | proposed (REQ-003) |
