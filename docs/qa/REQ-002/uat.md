Verdict: PARTIAL

# User acceptance testing: REQ-002 KAN-11: Secure cart and order APIs with JWT and take user from token

Live run: not done (no `sdlc env up`, no minikube, per instruction). Evidence is in-process: I ran `OrderFlowTest` (23/23) and `CartIsolationTest`, `CartUserRoutesCharacterizationTest`, `ApiErrorsTest` (all pass, stubbed downstreams). Other results are from [verification.md](verification.md).

## Scenarios
| Scenario | As (role) | Steps | Expected business outcome | Actual | Result |
| --- | --- | --- | --- | --- | --- |
| 1 | alice, bob (CUSTOMER) | Both add items; alice checks out (AC-5, AC-7) | Each sees only own cart and orders; stock down | In-process pass. Live on minikube NOT TESTED | NOT TESTED (live) |
| 2 | Shopper | No token, altered token, user token on reserve (AC-3, AC-4, AC-12) | 401, 401, 403; nothing changes | Recorded pass (TokenCasesTest, SecurityChainTest, ServiceTokenTest). Not rerun | PASS (recorded) |
| 3 | Operator, shopper | Pods Ready; products list without token (AC-11, AC-15) | Pods Ready; 200 | Products 200 in-process pass. Pods Ready NOT TESTED (P5) | PARTIAL |

## Business objectives
| Metric | Measurable? | How |
| --- | --- | --- |
| Tokenless accepted requests: all → 0 | Partly | 401 side: `auth_rejected` lines joined on requestId. Accepted side: no auth flag on `request` events (D1). Zero shown by tests only |
| Cart p95 < 300 ms; checkout p95 < 1 s (NFR-1) | Yes | TEST-1 load script (T18), client timings. Not run (a person runs it) |
| Checkout success and failure | Yes | `checkout` audit event (outcome, order id) in order-service logs |
| Stock 23 after CI checkout (AC-17) | Yes | CI job `End-to-end test`. Not run here |

## Business check
- Problem solved at API level in tests: a user's URL, query or body cannot reach or change another user's cart or orders (AC-5, AC-6).
- Shopper journey: cart, checkout and orders in the shop UI fail until REQ-003 (Q1 a, accepted by owner). Approver should weigh this.
- Old carts under typed names (R1) need the manual purge before first checkout (SEC-11). Not tested.
- Messages (`Unauthorized`, `Forbidden`, `cart is empty`, `only N left of <name>`) read clearly. `reservation failed` and `cart unavailable` are terse but adequate for API users.

## Defects
- D1 (medium, not blocker): success metric "tokenless accepted → 0" cannot be shown from production logs.

## Not tested
Live scenarios 1 to 3; AC-15 pod Ready; AC-17 CI e2e; NFR-1 load; SEC-11 purge; Playwright. Blocker (P5) stays open per [verification.md](verification.md).
