# Release plan: REQ-003 KAN-12: Angular login, register and logout UI

## Environment readiness
| Env | Config, secrets | Ready? |
| --- | --- | --- |
| Local (`npm start`) | REL-1 | No: REL-1, REQ-002 |
| minikube `shopkube` (UAT) | REQ-001/002 Secrets | No: REQ-002 not deployed |
| CI (throwaway minikube) | Made in job | No: REL-2 to REL-5 |

Migrations: none. Production: n/a. Do not use `sdlc env up`.

## Risk register
| ID | Risk | L | I | Mitigation | Contingency |
| --- | --- | --- | --- | --- | --- |
| R1 | Q1 (a) lets REQ-002 merge alone, breaking UI on `main` | H | H | Repo owner holds REQ-002 or ships REQ-003 same day | Roll back both if REQ-003 fails |
| R2 | XSS reads token in `sessionStorage` | L | H | CSP (REL-2), no `innerHTML` | Rotate `JWT_SECRET` |
| R3 | CSP blocks the app | M | M | Header and console checks | Remove CSP line |
| R4 | No frontend tests; stubs hide REQ-002 drift | M | H | REL-4; contract tests; UAT 1 | Fix frontend |
| R5 | Late response shows another user's data (AC-16) | L | H | Epoch guard, tests | Roll back |

## Release plan
- CI/CD: REL-4, REL-5.
- Feature flags: n/a.
- Migration order: n/a. REQ-001 and REQ-002 first, frontend last.
- Release steps: QA gate and R1 decided; CI green; merge per R1; `deploy.ps1`; post-release checks.
- Rollback trigger: valid login or register fails, or 5xx on `/api/` for 10 min; blank app or CSP errors; token or password in logs; another user's data shown.
- Rollback: `git revert` REQ-003 and REQ-002 together (REQ-003 alone restores the old `/{user}` UI); `deploy.ps1`. About 30 min.
- Release approval: `release` stage is disabled; the `qa` developer gate approves.

REL work items:
- REL-1 `frontend/proxy.conf.js` (not `.json`): add `/api/auth`, port 8084.
- REL-2 `frontend/nginx.conf`: CSP and headers (SEC-1, SEC-3); design says unchanged, architect confirms.
- REL-3 `frontend/angular.json`: `inlineCritical: false` (SEC-2).
- REL-4 CI frontend job: `ng test`, `npm audit --omit=dev`, TEST-1.
- REL-5 CI e2e job: `/login`, `/register` load; TEST-2 headers.
- REL-6 `package.json` and lockfile: router, Vitest, jsdom.
- REL-7 Repo owner: README, `sdlc.config.yaml`.

## Monitoring and post-release verification
Exists: auth events, `checkout`, nginx log. No alerts or dashboards.

| Check | How | When | Pass if |
| --- | --- | --- | --- |
| Smoke | UAT 1 in browser; `curl -I` on `/login` | right after deploy | all steps pass; CSP present |
| Error rate | log outcomes; nginx 5xx | first hour | no 5xx on `/api/` |
| Latency | `http.server.requests` on auth-service | first hour | p95 under 500 ms |
| Success metric | UAT 1 again | after 1 day | passes every run |
