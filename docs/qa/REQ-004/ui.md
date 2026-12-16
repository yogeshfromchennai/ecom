Verdict: N/A (REQ-004 changes no UI: no frontend file, screen, or gateway route is touched; no browser testing was run)

# UI, UX and accessibility testing: REQ-004 KAN-13: Deploy auth-service to Kubernetes and update CI/CD e2e test

## Environment
- Static review on branch `sdlc/REQ-004` at `a01ffcd`. No `sdlc env up`, no browser, no cluster access (per instructions).

## Why N/A
- REQ-004 is a `task`. `git diff d4ead13 HEAD` over `frontend/`, `k8s/`, `deploy.ps1`, `.github/` shows only `.github/workflows/ci-cd.yml` and `deploy.ps1` (3 lines added, 2 removed). Handover lists 4 code files: ci-cd.yml, one auth-service file, one root file, one doc.
- The spec work is `JWT_SECRET` for cart and order in `k8s/shopkube.yaml` (lines 129-130, 202-203), checks, e2e and docs. There is no `docs/design/REQ-004/ux.md`.
- The frontend and `frontend/nginx.conf` changes in the wider branch diff come from REQ-001 to REQ-003 (UI covered in `docs/qa/REQ-002/ui.md`, REQ-003 ux.md), not from this item.

## Static findings: gateway routing the frontend depends on
| Check | Result |
| --- | --- |
| `frontend/nginx.conf` `/api/auth/` rewrites `/api/x` to `/x` and proxies to `auth-service:8080` | OK |
| `k8s/shopkube.yaml` has Service `auth-service` on port 8080 (line 177-180) with probes and `JWT_SECRET` from `auth-secrets` | OK |
| `frontend/proxy.conf.js` dev proxy mirrors nginx (auth on 8084) | OK |
| 413 and 429 on auth return JSON, not nginx HTML | OK |
| Cart and order get `JWT_SECRET` from the same Secret as auth, so tokens issued via `/api/auth/login` are accepted behind the same gateway | OK (static) |
| Note: `/api/auth` (no trailing slash) is not matched by the auth location and falls back to the SPA `index.html`. The app only calls `/api/auth/<x>`, so no user impact | Info |
| Note: `/api/cart` and `/api/orders` are prefix matches without a slash (e.g. `/api/cartx` proxies to cart-service). Not a UI issue | Info |

## Needs a person
- After `deploy.ps1` on minikube: sign in and add to cart in a browser through the frontend pod, to confirm the Secret reaches all three services (not run here).
- Real-browser UI and accessibility for the auth screens belong to REQ-003.

## Defects
- None.
