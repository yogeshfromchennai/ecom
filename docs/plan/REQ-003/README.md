# Plan: REQ-003 KAN-12: Angular login, register and logout UI

<!-- Format: short. Keep this document under 600 words. -->

Status: proposed · Spec: specs/REQ-003.md · Design: docs/design/REQ-003/

## 1. Scope confirmation
- In this delivery: `/login`, `/register`, header with username and Logout, session handling (memory plus `sessionStorage`), interceptor, 401 and expiry handling, `/me` cart and order routes, frontend test runner and tests, CSP and security headers in nginx, CI changes.
- Not in this delivery: backend changes (REQ-001, REQ-002), password reset, refresh, admin UI (REQ-007), separate cart or order pages.
- Added by design: enforced CSP (SEC-1), `inlineCritical: false` (SEC-2), extra headers (SEC-3).
- Ships behind a feature flag: no.
- **Gate note:** `design/lld.md` and the spec say nginx is unchanged, but SEC-1 and SEC-3 require header changes in `frontend/nginx.conf`. T6 does this; the human gate should confirm. Also `proxy.conf.js` (not `.json`) is the real file (REL-1). `sdlc.config.yaml` test command (REL-7) is for the repo owner.

## 2. Work breakdown
| Covers | Task |
| --- | --- |
| AC-1 to AC-7, AC-19 (BR-6, BR-2) | T4 |
| AC-8, AC-9, AC-10, AC-15, AC-16, AC-20 (BR-1) | T5 |
| AC-11 to AC-14, AC-18 (BR-3, BR-4) | T3 |
| AC-17 (BR-5) | T2 |
| AC-21, REL-3, REL-6 | T1 |
| SEC-1, SEC-3, REL-1, REL-2 | T6 |
| SEC-2 | T1 |
| SEC-4, SEC-7, SEC-8 | T3 |
| SEC-5, SEC-6 | T2 |
| SEC-9 | T1 |
| TEST-1, TEST-2 | T7 |
| TEST-3 | T8 |
| REL-4, REL-5 | T9 |
| REL-7 | T10 |
| OPS-n | n/a: no operations.md items, no new server logs or alerts |

## 3. Technical tasks
| Task | Title | Area | Agent | Size | Depends on | Files |
| --- | --- | --- | --- | --- | --- | --- |
| T1 | Test runner, router dep, inlineCritical off, characterization tests | test | dev-coder | M | none | package.json, lock, angular.json, app.component.spec.ts |
| T2 | safeReturnUrl, messages, validators | frontend | dev-coder | M | T1 | src/app/auth/ helpers |
| T3 | AuthService, interceptor, guestGuard | frontend | dev-coder | L | T2 | src/app/auth/ |
| T4 | Login and register components, styles | frontend | dev-coder | M | T3 | auth components, styles.css |
| T5 | ShopComponent, /me service, header shell, routes, main.ts | frontend | dev-coder | L | T3, T4 | shop/, app.*, main.ts |
| T6 | nginx CSP and headers, proxy.conf.js | devops | dev-coder | S | none | nginx.conf, proxy.conf.js |
| T7 | TEST-1, TEST-2 scripts | test | dev-test-writer | S | none | frontend/scripts/ |
| T8 | TEST-3 source scan | test | dev-test-writer | S | T1 | source-scan.spec.ts |
| T9 | CI steps | devops | dev-coder | S | T1, T6, T7 | ci-cd.yml |
| T10 | README note | docs | dev-coder | S | none | README.md |

## 4. Dependencies and sequencing
- Other work items: REQ-001 (merged) and REQ-002 (recorded with `sdlc depends`): `/cart/me` and `/orders/me` do not exist until REQ-002. Merge order: REQ-002 then REQ-003, or the same day (release-plan R1).
- External blockers: REQ-002 Q1 merge order unanswered (repo owner); UAT needs both deployed on minikube.
- Waves: W1 T1, T6, T7, T10; W2 T2, T8, T9; W3 T3; W4 T4; W5 T5. Critical path 5: T1, T2, T3, T4, T5. `parallel_coders` is 3, so W1 runs in two batches.

```mermaid
flowchart LR
  T1 --> T2 --> T3 --> T4 --> T5
  T3 --> T5
  T1 --> T8
  T1 --> T9
  T6 --> T9
  T7 --> T9
  T10
```

## 5. Effort and capacity
- Tasks: 10 · Waves: 5 · Largest: T3, T5 (L). Retries most likely in T3 (401 parallel handling, epoch, storage edge cases) and T5 (moving characterization tests to `/me`).
- Frontend commands: `npm install`, `npx ng test --watch=false`, typecheck `npx tsc --noEmit -p tsconfig.app.json`, build `npx ng build --configuration production`.

## 6. Plan risks
- REQ-002 not merged or its `/me` contract changes: stubs hide drift (release R1, R4).
- CSP (T6) blocks the app if headers are dropped by nested `location` blocks or inline CSS remains; check with TEST-2.
- T1 adds dependencies; Angular 22.3 compatibility of the unit-test builder and vitest must be verified (SEC-9).
- T5 touches many files in one task; if it exceeds about 300 lines the coder may split off the shell and routes.
- T3 and T5 share the `app.component.spec.ts` lineage with T1: only T5 edits it after T1.
