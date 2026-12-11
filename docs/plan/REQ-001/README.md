# Plan: REQ-001 KAN-10: Create auth-service with register, login and JWT issuing

<!-- Format: short. Keep this document under 600 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

Status: proposed · Spec: specs/REQ-001.md · Design: docs/design/REQ-001/ (Option A, ADR-0001, ADR-0002)

## 1. Scope confirmation
- In this delivery: `auth-service` module (register, login, me, JWT, seed, Redis store); Redis AOF + PVC + password; cart-service `REDIS_PASSWORD`; nginx `/api/auth`; `deploy.ps1`, CI image build and e2e; Secret runbook; load and UAT scripts.
- Not in this delivery: token enforcement elsewhere, frontend login, refresh/revocation, account deletion (Q8); REQ-004 keeps GHCR publish and key mounting in cart/order.
- Design additions: Redis hardening (SEC-7), 1 KB filter (SEC-9), `limit_req` (SEC-1; if the gate declines, record R3 acceptance and drop it from T11).
- Ships behind a feature flag: no (the nginx route is the switch).
- Design inconsistencies, fixed in T1 and then coded to the fixed text:
  - SEC-8: audit hash is HMAC-SHA256 keyed from `JWT_SECRET`, not plain SHA-256 (lld, OPS-7). Built in T5.
  - SEC-2: lld lacks the placeholder-key check (`changeme`, repeated char) and role enum validation. Built in T7.
  - OPS-5 vs REL-7: expose `health` plus `metrics` (not health only); nginx still does not route `/actuator`. Built in T2.

## 2. Work breakdown
| Covers | Task |
| --- | --- |
| AC-1, AC-3 | T6, T8 |
| AC-2 | T7, T8 |
| AC-4, AC-5 (BR-1, BR-2) | T3, T8 |
| AC-6, AC-7 (BR-4) | T6, T8 |
| AC-8 | T8 (log capture) |
| AC-9 | T3 |
| AC-10, AC-11 | T8 |
| AC-12, AC-14 | T6, T9 |
| AC-13 | T7 |
| AC-15, AC-18 | T4, T9 |
| AC-16 | T11, T17 |
| AC-17 | T2, T14 |
| OPS-1 / OPS-2 / OPS-3 / OPS-4 | T2 / T10 / T11 / T12 |
| OPS-5, OPS-6 | T2, T7 |
| OPS-7, OPS-8, OPS-9 | T5, T5, T15 |
| SEC-1 / SEC-2 / SEC-3 / SEC-4 | T11 / T7 / T6 / T6 |
| SEC-5, SEC-10 | T3 |
| SEC-6, SEC-9 | T8 |
| SEC-7, SEC-8, SEC-11 | T10, T5, T18 |
| TEST-1, TEST-2 | T16, T17 |
| REL-1..REL-9 | T13, T14, T14, T10, T11, T12, T2, T10, T18 |

## 3. Technical tasks
| Task | Title | Area | Agent | Size | Depends on | Files |
| --- | --- | --- | --- | --- | --- | --- |
| T1 | Align design docs (SEC-8, SEC-2, OPS-5) | docs | dev-coder | S | none | docs/design/REQ-001/ |
| T2 | Module scaffold, root pom, Dockerfile, properties | backend | dev-coder | M | T1 | pom.xml, auth-service/ |
| T3 | User domain, rules, hasher, store port | backend | dev-coder | M | T2 | user/ |
| T4 | RedisUserStore | backend | dev-coder | S | T3 | user/RedisUserStore |
| T5 | Audit, metrics, RequestIdFilter | backend | dev-coder | M | T2 | audit/, web/RequestIdFilter |
| T6 | UserService, AdminSeeder | backend | dev-coder | M | T3, T4, T5 | user/ |
| T7 | JwtConfig, TokenService | backend | dev-coder | M | T3, T5 | token/ |
| T8 | Controller, security chain, errors, size filter | api | dev-coder | L | T6, T7 | web/ |
| T9 | Redis integration tests | test | dev-test-writer | M | T8 | src/test/.../integration |
| T10 | k8s manifest (auth, Redis, NetworkPolicy) | devops | dev-coder | M | none | k8s/shopkube.yaml |
| T11 | nginx route, cap, limit_req | devops | dev-coder | S | none | frontend/nginx.conf |
| T12 | cart Redis password + test | backend | dev-coder | S | none | cart-service/ |
| T13 | deploy.ps1 loop and preflight | devops | dev-coder | S | none | deploy.ps1 |
| T14 | ci-cd.yml image build and e2e | devops | dev-coder | M | T2, T10, T11 | .github/workflows/ci-cd.yml |
| T15 | Secrets and recovery runbook | docs | dev-coder | S | none | docs/runbooks/ |
| T16 | Load test (TEST-1) | test | dev-test-writer | S | T8 | auth-service/loadtest/ |
| T17 | UAT script (TEST-2) | test | dev-test-writer | S | T8, T11 | auth-service/uat/ |
| T18 | Dependency CVE check, Boot bump, non-root | devops | dev-coder | S | T9 | auth-service/pom.xml, Dockerfile |

## 4. Dependencies and sequencing
- Other work items: none recorded. REQ-004 overlaps (manifests, nginx, CI); this plan delivers them first, so REQ-004 must rebase on this merge.
- External blockers: operator creates Secrets `auth-secrets`, `redis-auth` before deploy (runbook T15); Docker on the CI runner for Testcontainers (else tag `@Tag("redis")` and run as UAT).
- Waves (`sdlc plan`): W1 T1, T10, T11, T12, T13, T15 (limit is 3 coders, so run in batches); W2 T2; W3 T3, T5, T14; W4 T4, T7; W5 T6; W6 T8; W7 T9, T16, T17; W8 T18. Critical path: T1, T2, T3, T4, T6, T8, T9, T18 (8).

```mermaid
flowchart LR
  T1 --> T2
  T2 --> T3 & T5 & T14
  T3 --> T4 & T7
  T5 --> T6 & T7
  T4 --> T6
  T6 --> T8
  T7 --> T8
  T8 --> T9 & T16 & T17
  T9 --> T18
  T10 --> T14
  T11 --> T14 & T17
```

## 5. Effort and capacity
- Tasks: 18 · Waves: 8 · Largest: T8 (L), T2, T3, T5, T6, T7 (M).
- `parallel_coders` is 3, so W1 (6 tasks) takes two rounds; the serial Java chain is the real limit.
- Likely retries: T8 (many exact error bodies), T7 (key and validator rules), T10 (Redis command and probes).

## 6. Plan risks
- T8 may exceed 300 lines; split tests into a follow-up task if it does.
- T10 changes Redis for cart too: cart e2e must pass before merge (rollback trigger in release-plan.md).
- R3 (password guessing): mitigated at the gateway only, nginx `limit_req` 5 r/s per IP, burst 10, 429 `Too many requests` (T11); spec Q6 allows no in-service limit.
- Top risk: Redis password or PVC change breaks cart-service on deploy (T10, T12 must ship together).
- Rollback trigger: smoke fails for 15 min, `/api/auth` 5xx above 5 in 5 min for 10 min, password/hash/token in logs, or cart e2e fails.
