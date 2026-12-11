# Release plan: REQ-001 KAN-10: Create auth-service with register, login and JWT issuing

Status: draft · Binding: spec Q1-Q9, ADR-0001, ADR-0002

## Environment readiness
| Environment | Config and secrets | Migrations | Access | Ready? |
| --- | --- | --- | --- | --- |
| local / dev (minikube `shopkube`) | Secrets `auth-secrets`, `redis-auth` (OPS-9) | none | repo owner | No: not built |
| CI e2e (ephemeral minikube) | Secrets per run (REL-3) | none | GitHub Actions | No: not changed |
| prod, staging | n/a: none exist | n/a | n/a | n/a |

## Risk register
| ID | Risk | Likelihood | Impact | Mitigation | Contingency |
| --- | --- | --- | --- | --- | --- |
| R1 | Secret missing: redis and cart fail | medium | high | REL-1 preflight | Create Secret, restart redis, cart, auth |
| R2 | nginx starts before auth Service: frontend crash-loops | medium | high | auth above frontend (REL-4) | Revert nginx route |
| R3 | Password guessing, no rate limit (spec R3) | high | medium | REL-5 `limit_req`, or gate accepts | Scale auth to 0 |
| R4 | Design and SEC verdict conflict (SEC-2, SEC-7, SEC-8, OPS-5) | high | medium | Fix design before development | QA review |
| R5 | Boot 3.3.5 CVEs; SEC-11 not run | medium | high | REL-9 before merge | Bump Boot 3.3.x |

## Release plan
- CI/CD: REL-2, REL-3, REL-9.
- Feature flag: n/a: no client calls the endpoints yet; the nginx route is the switch.
- Migrations: no schema change. Secrets first; one `deploy.ps1` run ships Redis, cart, auth and nginx together. Contract: none.
- Release steps:
  1. Create Secrets (OPS-9); check with `kubectl -n shopkube get secret`.
  2. Merge after CI `backend`, `frontend` and `e2e-minikube` pass.
  3. Run `deploy.ps1`; a failed rollout fails it.
  4. Smoke test.
  5. Release note: carts reset once.
- Rollback trigger: smoke fails for 15 min; `/api/auth` 5xx above 5 in 5 min for 10 min; password, hash or token in logs; cart or order e2e fails.
- Rollback code: `git revert` the merge and rerun `deploy.ps1`. Not `rollout undo`, because tag `1.0` is rebuilt. Auth only: delete auth Deployment and Service.
- Rollback data: none to migrate. Keep PVC `redis-data`; `auth:user:*` stays or is deleted by hand.
- Approval: `qa` developer gate. The `release` stage (release-manager) is disabled in `sdlc.config.yaml`; owner decides whether to enable it.

## REL work items
- REL-1 `deploy.ps1`: add auth-service to build loop; stop before apply if a Secret is missing.
- REL-2 `ci-cd.yml`: auth-service in minikube build, GHCR matrix and diagnostics.
- REL-3 `ci-cd.yml` e2e: create Secrets per run; check register, login, me, 401.
- REL-4 `k8s/shopkube.yaml`: auth Deployment and Service above `frontend`; Redis PVC, AOF, password, maxmemory below 128 Mi; cart `REDIS_PASSWORD`.
- REL-5 `frontend/nginx.conf`: `/api/auth` with 1 KB cap and JSON 413; `limit_req` unless gate accepts R3.
- REL-6 cart `application.properties`: Redis password; ships with REL-4.
- REL-7 auth `application.properties`: expose `metrics`; `.env.example`.
- REL-8 Redis password from a file, not argv (SEC-7), or gate accepts.
- REL-9 auth-service dependency check (SEC-11) before merge.

## Monitoring and post-release verification
| Check | How | When | Pass if |
| --- | --- | --- | --- |
| Smoke | Port-forward frontend; register, login, `/auth/me`, wrong password; grep logs for the password | right after deploy | 201; 200 with CUSTOMER; 200; identical 401; no hits; cart e2e passes |
| Restart | Delete auth pod, log in again (AC-15) | day 1 | 200 |
| Error rate | `kubectl logs deploy/auth-service` | first hour, every 15 min | no 500; at most 5 `store_error` per 5 min |
| Latency | Time 20 register, login and `/auth/me` calls | after smoke | p95 under 500 ms; `/auth/me` under 100 ms |
| Success metric | UAT 1-2 plus 24 h logs | after 1 day | valid register and login 100% succeed |

- Logs and metrics: OPS events (`register`, `login`, `store_error`) and `auth.*` counters (REL-7).
- Alerts: OPS R1-R5 thresholds, checked by hand. Dashboards: n/a: no Prometheus or Grafana.
