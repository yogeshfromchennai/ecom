Verdict: PARTIAL

<!-- Format: short. Keep this document under 400 words. -->

# Security testing: REQ-004 KAN-13: Deploy auth-service to Kubernetes and update CI/CD e2e test

Static review of branch `sdlc/REQ-004` at `a01ffcd`. The shell denied every Bash call (`check-manifest.ps1`, read-only `kubectl`), so nothing was run live. REQ-004 has no design/security.md; controls come from REQ-001 security.md (SEC-n) and spec "Done when".

## Security controls
| Control | Test (static) | Expected | Result |
| --- | --- | --- | --- |
| JWT_SECRET via `secretKeyRef` (cart, order) | `k8s/shopkube.yaml` 129-130, 202-203 | Secret `auth-secrets`, no literal | PASS |
| No literal secret / no Secret object in manifest | Read manifest; regex scan of repo | None; only test fixtures | PASS |
| SEC-8 Secret holders only auth, cart, order, product | `check-manifest.ps1` 78-82 vs manifest | Matches | PASS (script not run) |
| SEC-7 Redis password not in argv; NetworkPolicy | manifest 20-30, 55-66 | Config file, ingress auth+cart | PASS |
| SEC-1 login/register rate limit, 1k body cap | `frontend/nginx.conf` 54-69 | 429 / 413 JSON | PASS (config only) |
| SEC-11 non-root | cart, order, auth, product `runAsNonRoot` 10001; auth Dockerfile `USER 10001` | Yes | PASS |
| Probes | auth, cart, order, product readiness + liveness | Present | PASS |
| Exposure | Only `frontend` is NodePort; services ClusterIP; `/actuator` not routed | Yes | PASS |
| CI permissions | `contents: read`; `packages: write` only in publish job on `main` push; no `pull_request_target` | Least privilege | PASS |
| CI secrets | Random per run, `::add-mask::`, Secrets via stdin, no `set -x`; failure diagnostics skip logs; scan files removed `if: always()`; log scan step | No values in logs | PASS |
| Docs | README 30-42, `cart-order-jwt.md`: `create` not `apply`, values off argv | Yes | PASS |
| Secrets not in git | `.gitignore` covers `.env*` | Yes | PASS |

## Attacks tried (static)
| Category | Method | Result |
| --- | --- | --- |
| Secret in repo | Regex for secret/password/token literals | Only test fixtures |
| Secret leakage in CI | Read every `echo`, `expect`, diagnostics path | None found; URLs lose query strings, names masked |
| Forged token | CI asserts alg=none, tampered, no token all 401 (lines 214-219) | Covered, not run |
| Lateral Secret reads | Frontend, redis hold no `auth-secrets` | OK |

## Scanner results
`docs/dev/REQ-004/checks.md`: tests, build, npm audit, built-in secret scan pass. No backend audit, SAST or secrets command configured; not run here.

## Observations (low, not recorded as defects, no tool access)
- `redis:7-alpine`, Maven/JRE base images, `medyagh/setup-minikube@latest` and actions pinned by tag, not digest/SHA. App images are `:1.0` locally and `:latest` plus SHA on GHCR.
- frontend Deployment has no `securityContext` and no liveness probe; no pod sets `allowPrivilegeEscalation: false`, `readOnlyRootFilesystem` or drops capabilities; ServiceAccount token is automounted. Only Redis has a NetworkPolicy; direct pod access to auth/cart/order stays open (accepted in REQ-001).
- `deploy.ps1` `rollout restart` has no exit check (handover O2).

## Not verified (needs live access)
`check-manifest.ps1` run, `kubectl` state (Secret keys present, pods Ready, NetworkPolicy applied), CI run log scan on `main`, live 401/429 behavior.

## Defects
- None recorded. Verdict is PARTIAL only because live checks could not run.
