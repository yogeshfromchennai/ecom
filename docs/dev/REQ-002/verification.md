# Verification: REQ-002 KAN-11: Secure cart and order APIs with JWT and take user from token

Verdict: FAIL (one open item: AC-15 pod readiness and AC-17 deployed flow need a CI run or a person; no code defect found)

Scope: branch `sdlc/REQ-002` at `3e47c12`, re-verified after T22 (docs only: 8 files, 19 insertions and 19 deletions since `c272628`; spec lines 126 and 177). No product code changed since `dc1e73f` (diff check of cart, order, product, auth, frontend, k8s, .github, deploy.ps1), so the test results from the earlier pass still hold. Build and audit results are from [checks.md](checks.md) at `3e47c12`. No running app: `sdlc env up`, minikube, kubectl and deploy were not run, per instruction. Checks are automated tests, code and doc reading, and contract comparison. Live requests and Playwright are not run.

Result: 18 of 19 ACs verified by automated tests in the real security chain (AC-1 to AC-14, AC-15 for the probe status, AC-16, AC-18, AC-19). AC-15 pod Ready and AC-17 are CI or person checks and are not verified. 0 ACs verified against a running app. P1 to P4 resolved; O1 accepted.

## Checks

| Check | How (command) | Expected | Actual | Result |
| --- | --- | --- | --- | --- |
| 1a Backend test | `.\mvnw.cmd -B -ntp -q test` (root) | exit 0 | passed at `3e47c12` ([checks.md](checks.md)) | Pass (recorded) |
| 1b Backend build | `.\mvnw.cmd -B -ntp -q -DskipTests package` | builds | passed at `3e47c12` | Pass (recorded) |
| 1c Frontend typecheck, build, audit | `npx tsc --noEmit -p tsconfig.app.json`; `npx ng build --configuration production`; `npm audit --audit-level=high --omit=dev` | pass | passed at `3e47c12` | Pass (recorded) |
| 1d Fresh install, dirty machine | `npm install --no-audit --no-fund` (frontend) | clean install works | not re-run; no frontend or lockfile change since `dc1e73f` | Not run (no change) |
| 1e T22 doc consistency | `git diff --stat c272628 3e47c12`; grep for `Q1(b)`, `Hold the PR` in REQ-002 docs | 8 doc files; no stale decision | 8 files; REQ-002 docs clean (only Q1 question and Decisions history quote it); stale wording only in REQ-003 docs (Problems N1) | Pass (REQ-002) |
| 2a Migrations | n/a: none (handover.md, Changes) | n/a | n/a | n/a |
| 2b New settings documented | Read the three `.env.example` files vs operations.md table | `JWT_SECRET`, `RESERVE_SERVICE_TOKEN` blank with "none" default; URLs have defaults | as expected; no change since `dc1e73f` | Pass (read) |
| 2c Settings wired | Read `*/src/main/resources/application.properties` | `jwt.secret=${JWT_SECRET:}`, `reserve.service-token=${RESERVE_SERVICE_TOKEN:}` | as expected | Pass (read) |
| 2d No real secret in repo | Grep for JWT, PEM, AWS key patterns (excluding `.claude/`); built-in secret scan | placeholders only | secret scan passed at `3e47c12` ([checks.md](checks.md)) | Pass |
| 2e Secret scoping | Read `k8s/shopkube.yaml` secretKeyRef; `k8s/check-manifest.ps1` rules | `JWT_SECRET` in auth, cart, order, product; `RESERVE_SERVICE_TOKEN` in order, product | as expected (script not run: not in `stack.commands`) | Pass (read) |
| 3 Run it | `sdlc env up dev-verify --port 8090` | app answers | not run (instruction: no env up, no cluster) | Not run |
| 4a Paths, methods | Compare api.md with `CartController`, `OrderController`, `ProductController`, `docs/api/openapi.yaml` | match | match; old `/cart/{user}` and `/orders/{user}` removed | Pass (read) |
| 4b Error shape and codes | Read `ApiExceptionHandler`, `SecurityErrors`, `CheckoutException` | `{"error": ...}`; 400, 401, 403, 404, 405, 409, 502 | match | Pass (read) |
| 4c 401 challenge | `OrderFlowTest`, `SecurityChainTest` | `WWW-Authenticate: Bearer` on 401 | present | Pass (tests) |
| 4d Required field `productId` | `CartController.add`; `ApiErrorsTest` (lines 54-67) | `{}` or null `productId` gives 400 `Invalid request` | as expected (P1 fixed by T20) | Pass (read, tests) |
| 4e OpenAPI | n/a: hand-written `docs/api/openapi.yaml`, not generated; app not running, so no schema fetched | n/a | n/a | n/a |
| 5 AC-1 own cart, empty cart | `CartUserRoutesCharacterizationTest` (empty cart; prices and sort) | 200, `user`, `items:[]`, `total:0` | pass | Pass |
| 5 AC-2 change own cart | `CartUserRoutesCharacterizationTest`; `CartIsolationTest.removeAndClearTouchOnlyTheCallersKey`; `ApiErrorsTest` | today's responses; `{}` gives 400 | pass | Pass |
| 5 AC-3 no token | `SecurityChainTest`, `OrderFlowTest`, `CartIsolationTest.oldUserRoutesWithoutTokenAre401` | 401, nothing read or changed | pass | Pass |
| 5 AC-4 bad token | `cart`/`order`/`product` `TokenCasesTest`, `SecurityChainTest` | 401 `Unauthorized`, no cause | pass | Pass |
| 5 AC-5 isolation | `CartIsolationTest` (read, write, remove, clear, body with `bob`); `OrderFlowTest` (lines 410, 419) | only own data | pass | Pass |
| 5 AC-6 old routes | `CartIsolationTest.oldUserRoutesAre404AndTouchNothing`; `OrderFlowTest` (line 431) | 404, nothing changed | pass | Pass |
| 5 AC-7 checkout | `OrderFlowTest` (line 124): reserve per item, order for token `sub`, cart cleared, header forwarded | 201, CONFIRMED, stock down | pass (stubbed) | Pass |
| 5 AC-8 list orders | `OrderFlowTest` (line 391) | own only, newest first, `[]` | pass | Pass |
| 5 AC-9 empty cart | `OrderFlowTest` (line 150) | 400 `cart is empty`, no reserve | pass | Pass |
| 5 AC-10 insufficient stock | `OrderFlowTest` (lines 164, 181) | 409 `only N left of <name>`, cart kept | pass | Pass |
| 5 AC-11 public catalogue | product `SecurityChainTest` (line 20), `TokenCasesTest` (line 50) | 200 without token | pass | Pass |
| 5 AC-12 reserve service-only | product `ServiceTokenTest`, `SecurityChainTest` (lines 43, 54) | 401 no token, 403 user token | pass | Pass |
| 5 AC-13 service credential rejected | `OrderFlowTest` (line 230) | 502 `reservation failed`, no order | pass (stubbed) | Pass |
| 5 AC-14 forwarded token rejected | `OrderFlowTest` (line 193) | 401 `Unauthorized`, no reserve | pass (stubbed) | Pass |
| 5 AC-15 probes | `cart`/`order`/`product` `SecurityChainTest` probe tests | 200 without token; pods Ready | 200 pass; pods Ready not checked (no cluster, no CI run recorded) | Partial: pods open (P5) |
| 5 AC-16 weak or missing key | `SecretRulesTest`, `StartupRefusalTest`, `JwtConfigStartupTest`, `ServiceTokenConfigStartupTest` | startup refused, value not shown | pass | Pass |
| 5 AC-17 deployed flow | `ShoppingE2eWiringTest` checks the workflow file only; real run is CI job `End-to-end test` | add, checkout (stock 23), empty; 401 without token | not run here; no CI result recorded for `3e47c12` | Not verified (P5) |
| 5 AC-18 timeout or 5xx | `OrderFlowTest` (lines 207, 220, 245); `DownstreamClientsTest` (2 s) | 502 per step, no order, cart kept, reserve not retried | pass (stubbed) | Pass |
| 5 AC-19 clear fails after order | `OrderFlowTest` (lines 261, 282, 300) | 201, logged | pass | Pass |
| 6 Frontend smoke | Playwright against `npm run start` | journeys complete, no console errors, no failed calls | not run (no app). Static read: `frontend/src/app/shop.service.ts` lines 17-26 still call `/api/cart/{user}` and `/api/orders/{user}`; catalogue journey unaffected | Not run; cart, checkout, orders broken by design until REQ-003 (accepted, Q1 a) |
| 7a Cart read failure | `OrderFlowTest` (lines 207, 220) | cart 401 to 401; 5xx, timeout to 502 `cart unavailable` | pass (stubbed) | Pass |
| 7b Reserve failure | `OrderFlowTest` (lines 230, 245) | 409/404 relayed; 401/403 and 5xx to 502 | pass (stubbed) | Pass |
| 7c Timeouts | order `DownstreamClientsTest`; `OrderServiceApplication` | 2 s connect and read, no retry, redirects not followed | pass (code, tests) | Pass |
| 7d Log content | `AuditLog` takes no token, header, key or username; `RouteLogFilter` logs route pattern | no secrets in logs | pass (code) | Pass |
| 7e Edge routing | `frontend/nginx.conf` line 23 `/api/products` sets `X-Service-Token ""` | browser cannot send service token to reserve | pass (read) | Pass |

## Problems found

- **P1 FIXED (T20)** AC-2 (api.md, `POST /cart/me/items` requires `productId`): `{}` returned 404; now 400 `Invalid request`. Covered by `ApiErrorsTest` lines 54-67.
- **P2 FIXED** handover Build link: `docs/rtm/REQ-002.md` exists, so the link resolves.
- **P3 RESOLVED (T22)** Release wording: `operations.md:22`, `test-plan.md:90` and `release-plan.md:27` now say merge alone under Q1 (a). No "Hold the PR" or Q1 (b) remains in REQ-002 docs (check 1e).
- **P4 RESOLVED (T22)** Spec §4 (`specs/REQ-002.md:126`) now says `frontend/nginx.conf` gains the `X-Service-Token` strip; `:177` lists `frontend/nginx.conf` in Areas touched; `frontend/nginx.conf:23` sets the header to empty.
- **O1 ACCEPTED** SEC-9 CVE check not run for the three services (RK-3). Evidence: `specs/REQ-002.md` Decisions, 2026-12-16 10:27, accepted by yogeshfromchennai. `.sdlc/reviews/REQ-002-cve.md` still says "not run"; it should cite that entry (N3).
- **P5 OPEN (blocks PASS)** AC-15 pod Ready and AC-17 deployed flow are not verified in this run. Reproduce: on `sdlc/REQ-002` at `3e47c12`, run CI job `End-to-end test` (`.github/workflows/ci-cd.yml`) and check the three pods are Ready; or a person runs UAT scenario 3 on minikube (see [handover.md](handover.md)). To clear: record a green run here, or a person records in `specs/REQ-002.md` Decisions that AC-15 pod Ready and AC-17 are accepted as CI or UAT evidence.
- **N1 (non-blocking, REQ-003)** Stale Q1 (b): `docs/design/REQ-003/README.md:92` and `specs/REQ-003.md:242`. Fix in the REQ-003 pass.
- **N2 (non-blocking)** Working tree has an uncommitted `sdlc.config.yaml` change (`autonomous_loop.enabled: false`). Not in the branch commits; confirm it is intended before merge.
- **N3 (non-blocking)** `.sdlc/reviews/REQ-002-cve.md` says "not run"; add the O1 acceptance reference.

## Accepted gaps (not failures)

- Cart, checkout and orders UI broken until REQ-003 (RK-1, Q1 a).
- O1 SEC-9 CVE check not run (RK-3, spec Decisions 10:27).
- Cart quantity 0 or negative accepted; checkout then returns 409 `only N left of <name>`. Out of scope per spec.
- K1 (failed checkout keeps reserved stock), in-memory orders, no idempotency, no rate or size limits: per spec.
- HTTP unencrypted (TLS out of scope).
- Not an AC: NFR-1 load (TEST-1) is run by a person; not run here.
