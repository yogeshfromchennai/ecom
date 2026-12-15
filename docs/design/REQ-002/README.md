# Design: REQ-002 KAN-11: Secure cart and order APIs with JWT and take user from token

<!-- Format: short. Keep this document under 1,000 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

Status: approved · Spec: specs/REQ-002.md · Size: M

## Workstreams
<!-- Which design files this item needs. The architect ticks them; the orchestrator dispatches only those. -->
- [ ] data.md: n/a: no new fields; `cart:<user>` with `user` = `sub`; the R1 cleanup is in operations.md
- [x] api.md: API and integration design
- [ ] ux.md: n/a: API only; the UI is REQ-003 (Q1)
- [x] operations.md: deployment, observability, scaling, recovery
- [x] lld.md: detailed technical design and test design
- [x] security.md: threat model and security design

## Context
- Path `{user}` today in `CartController`, `OrderController`; `ProductController.reserve` open. Order and product have no tests.
- Rules to copy: `auth-service/.../token/JwtConfig.java` (ADR-0001). No call to auth-service per request (BR-2).
- Modules are standalone: root `pom.xml` and `cart-service/Dockerfile` build per folder, as do `deploy.ps1` and CI.
- Order RestClients have no timeouts (AC-18).
- `k8s/shopkube.yaml` mounts `JWT_SECRET` only in auth-service; probes are `/actuator/health/*`.
- Q1 open; design assumes (b), no shim.

## Options
Both options use `spring-boot-starter-oauth2-resource-server` and ADR-0003 for reserve; they differ in packaging (ADR-0004).

### Option A: Per-module security package
- How it works: cart, order and product each get `security/`: a decoder copied from the `JwtConfig` rules with the startup key check, a deny-by-default filter chain, JSON 401/403 handlers. Controllers take `sub` from the `Jwt` principal. Every module runs the same AC-4 token-case table.
- Pros: no build, Dockerfile or CI image change; modules stay standalone.
- Cons: three copies can drift from `JwtConfig`.
- Effort: M (4-5 days, including characterization tests).

### Option B: Shared `shopkube-security` Maven module
- How it works: the same classes in one new library module.
- Pros: one source of truth, tested once.
- Cons: Dockerfiles need the repo root as context; `deploy.ps1`, the CI image build and REQ-004 change. A new build pattern in a high-risk item.
- Effort: M+ (A plus 1-2 days).

Rejected: gateway-only `auth_request`. It calls auth-service on every request (BR-2), and direct pod calls skip it (BR-4).

## Recommendation
Option A, with ADR-0003 Option 1 (an opaque `X-Service-Token`). It meets every AC without changing the image build; shared token cases and review catch drift. Revisit B at a fifth verifier or RS256.

## High-level design
Backend services change; in the frontend only `frontend/nginx.conf` changes, to strip `X-Service-Token` (SEC-6).
- **cart-service**: `/cart/me...` with `user` = `sub` (AC-1, AC-2); `/{user}` routes removed (AC-6).
- **order-service**: `/orders/me/checkout` and `/orders/me`. It forwards `Authorization` to cart and sends only `X-Service-Token` to reserve. 2 s connect and read timeouts, no retry; error mapping for AC-9, AC-10, AC-13, AC-14, AC-18, AC-19.
- **product-service**: public `GET /products/**` and probes. Reserve needs `SERVICE_RESERVE`: a user JWT gets 403, no or bad credentials get 401 (AC-12).
- **All three**: startup refuses a weak key or credential (AC-16); audit events per spec section 6.
- **Ops**: `JWT_SECRET` in cart, order and product; Secret `service-credentials` in order and product; a `deploy.ps1` check; CI e2e on tokens; clear `cart:*` (R1).

```mermaid
flowchart LR
  B[Client + Bearer] --> N[nginx /api/*]
  N --> C[cart-service]
  N --> O[order-service]
  N --> P[product-service]
  O -->|Authorization forwarded, 2 s| C
  O -->|X-Service-Token, 2 s, no retry| P
  C -->|GET /products/id| P
  C --> R[(Redis cart:sub)]
  S1[[auth-secrets]] -.-> C & O & P
  S2[[service-credentials]] -.-> O & P
```

`docs/architecture/overview.md` is updated and marked "(proposed in REQ-002)". Details: api.md, lld.md, operations.md, security.md.

### Technology choices
| Choice | Why | Licence | Alternatives |
| --- | --- | --- | --- |
| `spring-boot-starter-oauth2-resource-server` and `-security` (+ `spring-security-test`) in cart, order, product | ADR-0001; already in auth-service; Boot BOM | Apache 2.0 | jjwt |
| Spring Boot parent 3.3.5 to 3.3.13 in cart, order, product (SEC-9) | Match auth-service; security fixes | Apache 2.0 | stay on 3.3.5 |

3.3.x has no OSS support (accepted gap); CVE check before merge (SEC-9). Dockerfiles run as non-root (SEC-10).

### Architecture decisions
- ADR-0003: Dedicated service credential for reserve (proposed; extended in this run)
- ADR-0004: Per-module copy of JWT verification (proposed)

## Migration, rollout and compatibility
- Data migration: delete `cart:*` at rollout (R1; demo data; cannot be undone).
- Backward compatibility: breaking by design (AC-6). The Angular cart, checkout and orders break until REQ-003.
- Rollout: create `service-credentials`, then `deploy.ps1` restarts all services. Under Q1(b), merge only together with REQ-003.
- Rollback: revert, redeploy; carts not restored.

## Cost and capacity
No new cost or pods; local HS256 checks keep NFR p95 targets.

## Traceability
| AC | Component / endpoint | Design file |
| --- | --- | --- |
| AC-1, AC-2 | cart `/cart/me...` | api.md, lld.md |
| AC-3, AC-4, AC-5 | filter chain and decoder per service; `sub` only | security.md, lld.md |
| AC-6 | `/{user}` mappings removed | api.md |
| AC-7 to AC-10 | `/orders/me/checkout`, `/orders/me` | api.md, lld.md |
| AC-11, AC-15 | public product reads, probes | security.md, operations.md |
| AC-12, AC-13 | reserve `SERVICE_RESERVE` (ADR-0003) | security.md, api.md |
| AC-14, AC-18, AC-19 | order-service error mapping and timeouts | api.md, lld.md |
| AC-16 | startup key and credential checks | lld.md, operations.md |
| AC-17 | manifest, `deploy.ps1`, CI e2e | operations.md |

## Risks
| Risk | Likelihood | Impact | Mitigation |
| --- | --- | --- | --- |
| **Q1 unanswered (gate decision):** UI broken on `main` (R3) | high | high | Confirm (b). `auto_merge: true` in `sdlc.config.yaml`: hold the REQ-002 PR until REQ-003 is ready |
| ADR-0001 trigger "key in more than three services" met (R2) | certain | high | Gate accepts or reopens; asymmetric keys are out of scope in the spec |
| Verifier copies drift | medium | high | Shared AC-4 table; review check (ADR-0004) |
| Order and product have no tests | high | medium | Characterization tests first |
| Credential replayable on plain HTTP | low | medium | Local demo; ADR-0003 follow-up |

## Decision
Approved by yogeshfromchennai on 2026-12-14 11:31.
