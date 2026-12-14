Verdict: PARTIAL

# User acceptance testing: REQ-001 KAN-10: Create auth-service with register, login and JWT issuing

<!-- Written by the qa-uat-tester acting as the business user. The human who approves the QA gate makes the
acceptance decision; this report is the evidence. -->

Run: 2026-12-14, local auth-service on port 8104 (no Redis, no Docker). `sdlc env up` not run: its backend command is `deploy.ps1`, which targets the shared minikube cluster `shopkube`.

## Scenarios
| Scenario | As (role) | Steps | Expected business outcome | Actual | Result |
| --- | --- | --- | --- | --- | --- |
| 1 Register, login, decode, me | Shopper (CUSTOMER) | Register alice, log in, decode token, call me | 201, then 200 with sub=alice and CUSTOMER | Not run: needs Redis. Validation paths of register checked (see below) | NOT RUN |
| 2 Wrong password vs unknown user | Shopper | Log in with wrong password and unknown user | Identical 401 | Not run: no user exists. Unknown user gives 503 without Redis, so not comparable | NOT RUN |
| 3 Admin survives pod restart | Admin | Seed admin, restart, log in as admin and alice | Both log in after restart | Not run on real Redis. D1 retest 2026-12-14 (fake Redis, Maven harness): admin seeded once Redis returns, no restart, login as ADMIN | NOT RUN (D1 verified on fake Redis) |
| 4 Start without signing key | Operator | Start with no JWT_SECRET | Refuses to start, key not shown | Exit 1: "JWT_SECRET must be set and at least 32 bytes"; no key in output | PASS |
| Extra: messages on bad input | Shopper | Weak password, bad username, me with no or malformed token, login without password, non-JSON type, unknown path, actuator env | Exact messages in AC-4, AC-5, AC-11 and api.md | All match: 400, 400, 401 Unauthorized with WWW-Authenticate, 400 Invalid request, 415, 404; /actuator/env 404 | PASS |
| Extra: 1 KB body cap | Shopper | Send a body over 1 KB | 413 Request too large | Not run: shell command refused by permission system (not retried). Verifier recorded PASS earlier | NOT RUN |

## Business objectives
<!-- For each success metric in the spec: can it be measured with what was built? How? -->
| Metric | Measurable? | How |
| --- | --- | --- |
| Success: valid register/login succeed 0 to 100% | Partly | `auth.register` and `auth.login` counters with outcome tags via `/actuator/metrics` (cluster-internal). Outage attempts are not counted (D2). Minikube run not done |
| Latency: register/login p95 under 500 ms, me under 100 ms | Yes, not measured | `http.server.requests` and `auth.bcrypt` timer (per verification.md 7f). Needs Redis and the TEST-1 load script |
| User story: cart and orders private to me | No, by scope | Needs token checks in cart and order services (out of scope, REQ-002). This item only gives the account and token |

Messages: validation and auth-failure texts are clear to a shopper. A 503 shows "Service unavailable" with no retry guidance (per spec).

## Defects
- D1 (medium, AC-12, blocker): admin seed skipped when Redis is down at boot. Retest 2026-12-14: VERIFIED on fake Redis (Maven harness `QaBlackBoxTest,AdminSeederTest`, 0 failures; the fake Redis is not real Redis). Real Redis still unverified.
- D2 (low, AC-2): 503 attempts on register and login are missing from the outcome counters, so the success ratio hides outages.

## Blockers
- Scenarios 1 to 3 and the 1 KB check need Redis. Docker is not in the allowed commands; no Redis binary exists on this machine. Fix: run `docker run -d --name shop-redis -p 6379:6379 redis:7-alpine` (auth-service/README.md) and re-run this report.
- `sdlc env up` would run `deploy.ps1` on the shared cluster. Fix: configure a local `deploy_test` run command.
