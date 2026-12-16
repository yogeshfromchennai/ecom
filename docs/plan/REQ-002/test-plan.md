# Test plan: REQ-002 KAN-11: Secure cart and order APIs with JWT and take user from token

<!-- Format: short. Keep this document under 600 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

<!-- Written by the plan-test-planner. Says which tests prove the work, at which level, with what data, and when
testing is done. The dev-test-writer and dev-code-reviewer follow it; QA uses it. -->

## Scope and approach
- In scope: spec section 2; SEC-6 nginx change.
- Out of scope: spec exclusions.
- Levels, fixtures, contracts: `lld.md` Test design.
- TEST-2 (first): cart, order, product characterization tests.

## Coverage
|Covers|Test level|What is checked|Automated?|
|---|---|---|---|
|AC-1|MockMvc|Own/empty cart|yes|
|AC-2|MockMvc|Changes, unknown product|yes|
|AC-3|MockMvc|All routes, state unchanged|yes|
|AC-4|MockMvc|`TokenCases`|yes|
|AC-5|MockMvc|alice/bob isolation|yes|
|AC-6|MockMvc|Old routes 404/401|yes|
|AC-7|MockMvc, e2e|Order, stock, cart|yes|
|AC-8|MockMvc|Own, newest first, `[]`|yes|
|AC-9|MockMvc|400, no reserve|yes|
|AC-10|MockMvc|409, cart kept|yes|
|AC-11|MockMvc|Public reads|yes|
|AC-12|MockMvc, e2e|401/403, direct, `/api`|yes|
|AC-13|MockMvc|502, cart kept|yes|
|AC-14|MockMvc|401, no reserve|yes|
|AC-15|MockMvc, e2e|Probes, pods Ready|yes|
|AC-16|Context runner|Startup refused, value hidden|yes|
|AC-17|e2e|Two users; stock 23; 401s|yes|
|AC-18|MockMvc, unit|5xx, timeout, refused; one reserve|yes|
|AC-19|MockMvc|201, failure logged|yes|
|NFR-1 latency|Load|TEST-1|partly|
|NFR-2 partial failure|MockMvc|AC-18, AC-19 rows|yes|
|NFR-3 restart|Minikube|Old token survives restart|no|
|NFR-4 compatibility|e2e|auth-issued token accepted|yes|
|NFR-5 accessibility|n/a: API only|n/a|n/a|
|SEC-1 to SEC-11|Security|Table below|mostly|

## Regression
- REQ-001 AC-1 to AC-18; no Replaces.
- `.\mvnw.cmd -B -ntp -q test` (auth needs Docker); CI `verify`, auth e2e.
- `RedisPasswordConfigTest`: add `@Test`, confirm four run.
- `k8s/check-manifest.ps1`: REQ-004 checks pass after OPS-3; extend per OPS-4.
- `npx ng build --configuration production`; nginx routes, response shapes (BR-5).

## Performance and load
TEST-1: minikube load script, after warm-up; a person runs it. Replicas unchanged.

|NFR|Scenario|Target|How measured|
|---|---|---|---|
|NFR-1 cart|20 users, 10 req/s, 5 min|p95 < 300 ms, no 5xx|Client timings|
|NFR-1 checkout|Fresh product-service; 160 one-unit checkouts (stock 163), 10 req/s|p95 < 1 s, no 5xx|Client timings|

## Security tests
|Mitigation|Test|
|---|---|
|SEC-1|`TokenCases` in three services; query token refused|
|SEC-2|Cart reply naming `bob`: owner stays alice; unlisted paths 401|
|SEC-3|No claim grants `SERVICE_RESERVE`; any `Authorization` defeats service header; bad credential 401; constant-time by review|
|SEC-4|Short, placeholder, space, non-ASCII, equals-key values refused|
|SEC-5|Stub headers: each credential only to its target; relay only 404/409|
|SEC-6|e2e: real credential via `/api` gets 401|
|SEC-7|Log/error capture: no secrets, usernames, downstream bodies; bad `X-Request-Id` replaced; e2e scans logs|
|SEC-8|Manifest secret scoping; review CI masking, no `set -x`|
|SEC-9|Boot 3.3.13; CVE scan (person, NVD key)|
|SEC-10|Manifest or Dockerfile review: non-root; pods Ready|
|SEC-11|Manual: no `cart:*` after purge|

Fuzzing: bad JSON, types, path ids (400); 405, 415.

## UAT
A person creates Secrets and deploys (shared cluster); CI e2e scripts most steps.

|Scenario|Steps|Expected|
|---|---|---|
|1|alice, bob add; alice checks out|AC-5, AC-7|
|2|No token, altered token, user token on reserve|401, 401, 403|
|3|Check pods, list products tokenless|Ready, 200|

## Test data and environments
- Data: throwaway users, test-only keys, seeded products.
- Environments: JVM with stubs; CI minikube; `shopkube`.

## Entry and exit criteria
- Start: TEST-2 passes on unchanged code.
- Done: all must and should ACs, regression, e2e green; NFR-1 met; no unaccepted high CVE or finding (R2 accepted at gate); merges alone (Q1(a)); UI journeys stay broken until REQ-003.
- Untested (accepted): stalled response body, K1.
