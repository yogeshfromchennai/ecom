# Release plan: REQ-002 KAN-11: Secure cart and order APIs with JWT and take user from token

<!-- Format: short. Keep this document under 500 words. -->

## Environment readiness
| Environment | Config, secrets, migrations | Ready? |
| --- | --- | --- |
| local minikube `shopkube` (only deployed env) | `service-credentials` (new); `JWT_SECRET` in cart, order, product; `cart:*` purge (SEC-11) | No: not built |
| CI minikube (per run) | Generated Secrets; add `service-credentials` (OPS-6) | No: e2e on old routes |

No staging or prod. REQ-001 merged (PR #10).

## Risk register
| ID | Risk | L / I | Mitigation | Contingency |
| --- | --- | --- | --- | --- |
| RK-1 | UI cart, checkout, orders broken on `main` until REQ-003 | certain / H | Accepted by Q1(a) | Revert REQ-002 |
| RK-2 | Secret missing or mismatched; manifest check fails now | H / H | OPS-3, OPS-5 preflight | R6-R7; trigger (d) |
| RK-3 | Boot 3.3.x CVEs unscanned (SEC-9) | M / H | Boot 3.3.13; REL-2 | Gate accepts gap |
| RK-4 | Key holder mints any token (spec R2) | certain / H | SEC-8 | Gate accepts, local only |

## Release plan
- CI/CD: OPS-6, REL-4; rebase on REQ-004 first; REQ-002 merges alone (Q1(a); `publish-images`).
- Feature flags: n/a: no compatibility window (AC-6); a bypass flag reopens BOLA.
- Migrations: no schema. Order: Secrets, deploy, then purge `cart:*` once (irreversible).
- Release steps:
  1. Q1(a) recorded; `auto_merge` stays `true`.
  2. CI green (REL-2, REL-4); REQ-002 merges alone.
  3. Create `service-credentials` (OPS-11 runbook).
  4. `deploy.ps1`; pods Ready; purge `cart:*` once.
  5. Smoke test (REL-1).
- Approval: step 2 merge under the `development` gate (`release` gate disabled).
- Rollback trigger: (a) forged or token-less call succeeds (AC-3, AC-4, AC-12); (b) secret or token in logs (SEC-7); (c) checkout 502 for 15 min after R6-R8; (d) pods not Ready 15 min after Secret fix.
- Rollback: `git revert` the REQ-002 merge, then `deploy.ps1` (not `rollout undo`). Carts stay lost; reserve reopens.

## Work items
- REL-1: `k8s/probe.ps1`: read-only smoke and day probe.
- REL-2: CVE check, three services; record in `.sdlc/reviews/`.
- REL-3: Route log (no user or token) for the success metric.
- REL-4: CI runs `k8s/check-manifest.ps1` before deploy.

## Monitoring and post-release verification
| Check | How | When | Pass if |
| --- | --- | --- | --- |
| Smoke | REL-1: login, add, checkout, no-token 401, user-token reserve 403 | after deploy | AC-1, AC-7, AC-3, AC-12 hold |
| Errors | Log counts of rejection and downstream-failure events | first hour | Under operations.md thresholds |
| Latency | `checkout` `durationMs`; probe times cart calls | first hour | Cart p95 < 300 ms, checkout p95 < 1 s |
| Success metric | REL-1 rerun: bad tokens, user token on reserve | 1 day | Zero unexpected 2xx |

Alerts: none, checked by hand. Dashboards: none.
