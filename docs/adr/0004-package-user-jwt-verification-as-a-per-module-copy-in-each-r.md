# ADR-0004: Package user JWT verification as a per-module copy in each resource service

Status: accepted (2026-12-14 11:31, yogeshfromchennai) · Date: 2026-12-14 · Work item: REQ-002
<!-- Status: proposed → accepted (set by Agentic SDLC when the design gate is approved) → superseded by ADR-nnnn -->

## Context
- REQ-002 BR-2: cart, order and product services must accept tokens exactly as auth-service does. ADR-0001 fixes the key and the rules (`auth-service/.../token/JwtConfig.java`: HS256 only, `exp`, non-blank `sub`, known `roles`, 60 s skew, startup key check).
- Each module is built on its own: root `pom.xml` is only an aggregator ("each module stays independently buildable"), and each `Dockerfile` (e.g. `cart-service/Dockerfile`) copies only its own `pom.xml` and `src`. `deploy.ps1` and CI build images with the module folder as context.
- Today there is no shared code between services.

## Decision drivers
- One behaviour for every verifier (ADR-0001 driver; no drift).
- No change to how images are built (the REQ-004 overlap stays small).
- Smallest change that is easy to test with MockMvc in each module.

## Options considered
### Option 1: Per-module copy
Each of cart, order and product services gets its own small `security` package: the decoder config (a copy of the rules in `JwtConfig`), a stateless `SecurityFilterChain` that denies by default, and JSON 401/403 handlers. Every module runs the same table of token test cases (AC-4).
- Pros: no build change; each module stays standalone; matches the code today.
- Cons: about 3 copies of 100-150 lines; a future rule change has to be made in four places (the shared test table catches drift only if it is also updated).

### Option 2: Shared `shopkube-security` Maven module
A new library module with the decoder, the filter chain building blocks and the error handlers; cart, order and product services (and later auth-service) depend on it.
- Pros: one source of truth; the rules are fixed and tested once.
- Cons: modules are no longer standalone. Every Dockerfile needs the repo root as context (or a published artifact), and `deploy.ps1`, the CI image build and REQ-004 have to change. This is a new build pattern.

### Option 3: Verify only at the nginx gateway (`auth_request` to `/auth/me`)
- Rejected: calls auth-service on every request (against BR-2), and direct pod calls bypass it (against BR-4 and AC-12).

## Decision
We will put a copy of the ADR-0001 verification rules in each resource service (Option 1). The same token test cases run in every module, and auth-service is not changed.

## Consequences
- Easier: no build or image change; each service can be reviewed and tested on its own.
- Harder: changing a rule means changing four modules and the shared test table. Reviewers check that every copy matches `JwtConfig`.
- Follow-up: move to Option 2 (or to RS256 with JWKS per ADR-0001) when a fifth verifier arrives or the rules change. ADR-0001's trigger, "the key reaches more than three services", is met by REQ-002 (auth, cart, order, product).

Found in the build (2026-12-16, REQ-002; decision unchanged):
- Each resource module copies more than the decoder: `security/` (decoder, key rules, chain, JSON errors), `audit/` (JSON lines, request id, route line) and the `TokenCases` test table. A drift in any of them shows in logs as well as in auth decisions.
- Auth's `JwtConfig` is the reference. A rule change means editing auth and the three copies, then re-running the three `TokenCases` tables (cart, order, product); auth has no such table.
- The copies are not identical by design: product-service also checks `RESERVE_SERVICE_TOKEN` (`ServiceTokenConfig`), and order-service adds the downstream clients. Reviewers must check the shared rules, not the whole file.
- Plain copying did not need a build change: each Dockerfile still copies only its own module (Option 2 is not needed yet).
