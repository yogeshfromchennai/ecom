# Verification: REQ-002 KAN-11: Secure cart and order APIs with JWT and take user from token

Verdict: NOT READY (O1 open; P3, P4 open)

Scope: branch `sdlc/REQ-002` at `dc1e73f` (re-read for P1 and P2 after T20; the build and audit runs in [checks.md](checks.md) are still the ones recorded at `428493b`). No running app (`sdlc env up`, minikube, kubectl and deploy.ps1 not run, per instruction). Checks are automated tests, code reading and contract comparison. Live requests, Playwright and fault injection are not run; CI or QA must confirm them.

Result: 18 of 19 ACs verified by automated tests in the real security chain (AC-1 to AC-16, AC-18, AC-19). AC-17 is CI e2e only. No AC fails. Of the four problems first found, P1 and P2 are fixed; two (P3, P4) still need fixing before QA. One open item (SEC-9 CVE check) awaits a human decision.

## Checks

| Check | How (command) | Expected | Actual | Result |
| --- | --- | --- | --- | --- |
| 1a Backend test | `./mvnw.cmd -B -ntp -q test` (root) | exit 0, no Maven `[ERROR]` | no errors in output; all three modules ran; run at `dc1e73f` (Scope line) | Pass |
| 1b Backend build | `.\mvnw.cmd -B -ntp -q -DskipTests package` | builds | passed at 428493b ([checks.md](checks.md)) | Pass (recorded) |
| 1c Frontend typecheck, build, audit | `npx tsc --noEmit -p tsconfig.app.json`, `npx ng build --configuration production`, `npm audit --audit-level=high --omit=dev` | pass | passed at 428493b ([checks.md](checks.md)) | Pass (recorded) |
| 1d Fresh install, dirty-machine check | `npm install --no-audit --no-fund` | clean install works | not re-run | Not run |
| 2a Migrations | n/a: none (handover.md, Changes) | n/a | n/a | n/a |
| 2b New settings documented | Read `cart-service/.env.example`, `order-service/.env.example`, `product-service/.env.example` vs operations.md table | `JWT_SECRET`, `RESERVE_SERVICE_TOKEN` blank with "none" default; URLs have defaults | as expected | Pass |
| 2c Settings wired | Read `*/src/main/resources/application.properties` | `jwt.secret=${JWT_SECRET:}`, `reserve.service-token=${RESERVE_SERVICE_TOKEN:}` | as expected | Pass |
| 2d No real secret in repo | Grep for JWT, PEM, AWS key patterns (excluding `.claude/`) | only placeholder tokens in `docs/api/openapi.yaml` and REQ-001 `api.md` | as expected; secret scan in [checks.md](checks.md) passed | Pass |
| 2e Secret scoping | Read `k8s/shopkube.yaml` secretKeyRef; `k8s/check-manifest.ps1` rules | `JWT_SECRET` in auth, cart, order, product; `RESERVE_SERVICE_TOKEN` in order, product only | as expected (script not run: not in `stack.commands`) | Pass (read) |
| 3 Run it | `sdlc env up dev-verify --port 8090` | app answers | forbidden for this run (cluster) | Not run |
| 4a Paths, methods | Compare api.md with `CartController`, `OrderController`, `ProductController`; `docs/api/openapi.yaml` | match | match; old `/cart/{user}` and `/orders/{user}` routes removed | Pass |
| 4b Error shape and codes | Read `ApiExceptionHandler` (cart, order), `SecurityErrors`, `CheckoutException` paths | `{"error": ...}`; 400, 401, 403, 404, 405, 409, 502 as in api.md | match | Pass |
| 4c 401 challenge | `OrderFlowTest` (`WWW-Authenticate: Bearer`), `SecurityChainTest` | header on 401 | present | Pass |
| 4d Required field `productId` | Code: `AddItemRequest(Long productId, ...)`; `CartController.add` rejects null `productId`; `ApiErrorsTest` (lines 54-67) | `POST /cart/me/items` with `{}` or null `productId` gives 400 `Invalid request` (api.md schema requires it) | `CartController.add` returns 400 `Invalid request`; `missingProductIdIs400` and `nullProductIdIs400` cover both bodies (tests not re-run here) | Pass (read); P1 fixed by T20 |
| 4e OpenAPI | n/a: hand-written contract (`docs/api/openapi.yaml`), not generated | n/a | n/a | n/a |
| 5 AC-1 own cart, empty cart | `CartUserRoutesCharacterizationTest.getEmptyCartReturnsUserEmptyItemsAndZeroTotal`, `getCartPricesLinesFromProductServiceSortedByProductId` | 200, `user`, `items:[]`, `total:0` | pass | Pass |
| 5 AC-2 change own cart | `CartUserRoutesCharacterizationTest` (post, qty, unknown product, delete item, clear), `CartIsolationTest.removeAndClearTouchOnlyTheCallersKey` | today's responses | pass | Pass |
| 5 AC-3 no token | `SecurityChainTest` (line 69), `OrderFlowTest` (line 445), `CartIsolationTest.oldUserRoutesWithoutTokenAre401` | 401, nothing read or changed | pass | Pass |
| 5 AC-4 bad token | `cart`/`order`/`product` `TokenCasesTest` and `SecurityChainTest` (shared `TokenCases`) | 401 `Unauthorized`, no cause | pass | Pass |
| 5 AC-5 isolation | `CartIsolationTest` (read, write, remove, clear, body with `bob`), `OrderFlowTest` (line 410, 419) | only own data | pass | Pass |
| 5 AC-6 old routes | `CartIsolationTest.oldUserRoutesAre404AndTouchNothing`, `OrderFlowTest` (line 431) | 404, nothing changed | pass | Pass |
| 5 AC-7 checkout | `OrderFlowTest` (line 124): reserve per item, order for token `sub`, cart cleared, caller header forwarded | 201, CONFIRMED, stock down | pass | Pass |
| 5 AC-8 list orders | `OrderFlowTest` (line 391) | own only, newest first, `[]` | pass | Pass |
| 5 AC-9 empty cart | `OrderFlowTest` (line 150) | 400 `cart is empty`, no reserve | pass | Pass |
| 5 AC-10 insufficient stock | `OrderFlowTest` (line 164, 181) | 409 `only N left of <name>`, cart kept | pass | Pass |
| 5 AC-11 public catalogue | `product` `SecurityChainTest` (line 20), `TokenCasesTest` (line 50) | 200 without token, even broken header | pass | Pass |
| 5 AC-12 reserve service-only | `product` `ServiceTokenTest`, `SecurityChainTest` (lines 43, 54) | 401 no token, 403 user token | pass | Pass |
| 5 AC-13 service credential rejected | `OrderFlowTest` (line 230) | 502 `reservation failed`, no order | pass | Pass |
| 5 AC-14 forwarded token rejected | `OrderFlowTest` (line 193) | 401 `Unauthorized`, no reserve | pass | Pass |
| 5 AC-15 probes | `cart`/`order`/`product` `SecurityChainTest` probe tests; probes enabled in properties | 200 without token; pods Ready | tests pass; Ready not checked (no cluster) | Pass (tests); pods: not run |
| 5 AC-16 weak or missing key | `SecretRulesTest`, `StartupRefusalTest`, `JwtConfigStartupTest`, `ServiceTokenConfigStartupTest` | startup refused, value not shown | pass | Pass |
| 5 AC-17 deployed flow | CI e2e in `.github/workflows/ci-cd.yml` (lines 106-240) | add, checkout (stock 23), empty; 401 without token | not run here | CI only |
| 5 AC-18 timeout or 5xx | `OrderFlowTest` (lines 207, 220, 245), `DownstreamClientsTest` (2 s default timeout) | 502 per step, no order, cart kept, reserve not retried | pass (stubbed) | Pass |
| 5 AC-19 clear fails after order | `OrderFlowTest` (lines 261, 282, 300) | 201, logged | pass | Pass |
| 6 Frontend smoke | Playwright run | journeys, no console errors | not run (no running app); `shop.service.ts` still calls `/api/cart/{user}` and `/api/orders/{user}` (R3, Q1 a) | Not run; broken by design until REQ-003 |
| 7a Cart read failure | `OrderFlowTest` (lines 207, 220) | cart 401 to 401; 5xx, timeout to 502 `cart unavailable` | pass (stubbed) | Pass |
| 7b Reserve failure | `OrderFlowTest` (lines 230, 245) | 409/404 relayed; 401/403 and 5xx to 502 | pass (stubbed) | Pass |
| 7c Timeouts | `order` `DownstreamClientsTest`; `OrderServiceApplication` 2 s connect and read, redirects not followed | 2 s, no retry | pass (code, test) | Pass |
| 7d Log content | `AuditLog` methods take no token, header, key or username; `RouteLogFilter` logs route pattern | no secrets in logs | pass (code) | Pass |
| 7e Edge routing | `frontend/nginx.conf` `/api/products` sets `X-Service-Token ""` | browser cannot reach reserve with service token | pass (read) | Pass |

## Problems found

- P1 FIXED (T20) AC-2 (api.md, POST /cart/me/items, required `productId`): `{}` used to return 404 `unknown product`. Now `productId` is required and `CartController.add` returns 400 `Invalid request`; `ApiErrorsTest` lines 54-67 cover `{}` and null `productId`.
- P2 FIXED docs (handover, Build section): `docs/rtm/REQ-002.md` now exists, so the link resolves.
- P3 docs (release, not an AC): `operations.md` says "Hold the PR" and `test-plan.md` says merge with REQ-003 (Q1(b)), but the recorded decision is Q1(a), merge alone with the UI broken until REQ-003. Reproduce: compare the three documents. Fix: align them or confirm (a) with the repo owner.
- P4 docs (spec §4): says `frontend/nginx.conf` unchanged, but SEC-6 (T12) adds the `X-Service-Token` strip on `/api/products`. Reproduce: read spec §4 and `frontend/nginx.conf` lines 21-26. Fix: update the spec line.

## Open items (awaiting human decision)

- O1 SEC-9 CVE check not run for cart-service, order-service or product-service (`.sdlc/reviews/REQ-002-cve.md`: "not run"). The plan lists it as risk RK-3, but `specs/REQ-002.md` Decisions has no entry accepting it, so it is not an accepted gap. A person must either run `trivy fs` on each service folder (or enable Dependabot alerts) and record the result, or record explicit acceptance of RK-3 in `specs/REQ-002.md` Decisions. This verification does not record any acceptance. The design requires the CVE check before merge (`docs/design/REQ-002/README.md:74`, `docs/design/REQ-002/security.md:70`), so the merge condition is not met, and the release gate is unmet too: `docs/plan/REQ-002/release-plan.md:27` requires "CI green (REL-2, REL-4)", and CI has no backend CVE step.

## Accepted gaps (not failures)

- Cart quantity 0 or negative is accepted; checkout then returns 409 `only N left of <name>` (misleading), cart kept. Out of scope per spec.
- K1 (failed checkout keeps reserved stock), in-memory orders, no idempotency, no rate limits: per spec.
- AC-17, NFR-1 load (TEST-1) and pod readiness: CI or a person.
