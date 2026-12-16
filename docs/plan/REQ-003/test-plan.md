# Test plan: REQ-003 KAN-12: Angular login, register and logout UI

<!-- Format: short. Keep this document under 600 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

## Scope and approach
- In scope: all frontend changes in lld.md (auth, shop, interceptor, guards, forms), CI `frontend` job, nginx headers, production build output.
- Out of scope: backend behaviour (REQ-001, REQ-002 own it); real-backend contract is covered by UAT only.
- Levels: unit (pure functions, `AuthService`, interceptor, guard), component (TestBed, `HttpTestingController`, `RouterTestingHarness`), build/config checks (TEST-1, TEST-2), UAT. No e2e. Runner vitest + jsdom, fake timers, no network (`docs/standards/testing.md`).
- Each test name or comment cites its `AC-n` / `SEC-n`.

## Coverage
| Covers | Test level | What is checked | Automated? |
| --- | --- | --- | --- |
| AC-1 | component Register | 201 then login, session, lands `/`, empty cart, "No orders yet." | yes |
| AC-2 | component Login | `ALICE` sends as typed, header shows `alice`, data loads | yes |
| AC-3 | component Login | 401 message, no session, username kept, password cleared, no expiry handling | yes |
| AC-4 | component | each field message; lengths 2, 33, 7, 73; zero requests | yes |
| AC-5 | component Register | 409/400 `error` text shown, not logged in | yes |
| AC-6 | component | table-driven 429, 5xx, 0, 10 s timeout; form reusable; no retry | yes |
| AC-7 | component | login fails after 201 gives `/login` with notice | yes |
| AC-8 | component Shop | "Log in" links, zero cart/order requests | yes |
| AC-9 | component Shop | click goes to `/login?returnUrl=/`, no request, no auto-add | yes |
| AC-10 | service + component | exact `/me` URLs and methods; no "Shopper" input | yes |
| AC-11 | interceptor unit | Bearer on `/api/`; absent on login, register, non-`/api/` | yes |
| AC-12 | `AuthService` unit | reload restores; `localStorage`, cookie empty; stored JSON has 4 keys | yes |
| AC-13 | `AuthService` unit | expired/malformed removed, no token; mid-session expiry leads to AC-14 | yes |
| AC-14 | interceptor + service | parallel 401s give one redirect, notice, cleared panels, no replay | yes |
| AC-15 | service + Shop | storage and panels cleared, on `/`, reload stays out | yes |
| AC-16 | Shop component | late response after logout or user switch discarded (epoch) | yes |
| AC-17 | unit `safeReturnUrl` | all listed crafted inputs give `/` | yes |
| AC-18 | guard unit | logged in gives `UrlTree('/')` | yes |
| AC-19 | component | double click and Enter: one request, disabled | yes |
| AC-20 | Shop component | 400/404/409/502 show text, session kept; HTML 502 body hidden | yes |
| AC-21 | CI | `ng test` and production build pass; deep links by UAT 1 | yes (CI) / UAT |
| NFR latency | component | restore and validation under 100 ms, no extra request | yes |
| NFR size | build | see Performance | yes |
| NFR availability | component | auth 503 fails only login/register; shop calls unaffected | yes |
| NFR recovery | unit | `sessionStorage` throws: session kept in memory | yes |
| NFR compatibility | n/a | latest two Chrome, Edge, Firefox, Safari | no: person, UAT 1 on Chrome and Firefox |
| NFR accessibility | component + manual | labels, `aria-live` errors, focus on error, `aria-disabled` | partly: keyboard and screen reader by person |
| NFR usability | component | `autocomplete` attributes; paste works | yes |

## Regression
- T1 characterization tests of today's `AppComponent` (cart, checkout, orders, error text) on `/{user}` routes, then moved to `ShopComponent` on `/me` routes (lld.md).
- REQ-001 ACs are not replayed; stubs reuse api.md examples (contract table test).
- Suites: `npx ng test --watch=false`, `npx tsc --noEmit -p tsconfig.app.json`, `npx ng build --configuration production`, `npm audit --audit-level=high --omit=dev`.
- Backend `mvnw.cmd -B -ntp -q test` only if backend files change (none planned).

## Performance and load
| NFR | Scenario | Target | How measured |
| --- | --- | --- | --- |
| Size | production build before and after | initial transfer growth under 100 KB | TEST-1 compares gzip size of initial chunks to a baseline recorded from `main` |
| Latency | restore with 1 session; validators on 73-char input | under 100 ms | unit test with `performance.now()` bound, loose to avoid flake |
| Load | n/a: no new server load, throttling is REQ-001 | n/a | n/a |

## Security tests
| Mitigation | Test |
| --- | --- |
| SEC-1 | TEST-2 header check on `/`, `/login`, `/api/` response; UAT console has no CSP errors |
| SEC-2 | TEST-1: built `index.html` has no inline `<script>`, no `onload=` |
| SEC-3 | TEST-2: nosniff, Referrer-Policy, Permissions-Policy, `no-cache` for `/index.html` |
| SEC-4 | interceptor: `//evil.example/api/x`, `https://evil.example/api/x`, `/api/auth/login?x`, `/apix`, expired |
| SEC-5 | TEST-3 source scan; component test: `<img onerror>` in server `error` renders as text, cut at 200 chars |
| SEC-6 | `safeReturnUrl`: AC-17 inputs plus `/\evil.example`, `%2F%2Fevil.example`; spy shows `navigateByUrl` only |
| SEC-7 | AC-14, AC-16 tests; one logout on 5 parallel 401s |
| SEC-8 | spy on `console.*` during all auth tests (never called); restore rejects bad token shape, wrong types, oversized; only one key written |
| SEC-9 | CI `npm audit` gate; full `npm audit` reviewed by code reviewer, findings recorded |
- Also: HTML in username/error is escaped; authorization is server-side (n/a here).

## UAT
| Scenario | Steps | Expected |
| --- | --- | --- |
| 1 (person, minikube) | register new user, add, check out, view order, logout; open `/login` by URL | AC-1, AC-10, AC-15, AC-21 pass |
| 2 (person) | logged out "Add to cart", log in, back; wrong password | AC-9, AC-3 |
| 3 (person) | corrupt stored token, add to cart | redirect and return, AC-14 |
Agent cannot run these: they need REQ-001 and REQ-002 deployed on minikube; no UAT script (`sdlc env up` is not used).

## Test data and environments
- Data: builders in `src/testing/fixtures.ts`; fixed clock; throwaway usernames in UAT.
- Environments: CI `frontend` job (Node, jsdom); minikube `shopkube` for UAT and TEST-2.

## Entry and exit criteria
- Start testing when: runner installed (T1), REQ-002 `/me` contract in `docs/design/REQ-002/api.md` is stable.
- Done when: all must ACs pass in automated tests; regression suite green; NFR targets met; no open high-severity findings.

## Extra test work for the task planner
- TEST-1: build-output check script (SEC-2, size baseline), run in CI after `ng build`.
- TEST-2: `curl -I` header check script for SEC-1, SEC-3 (runs against nginx container or minikube).
- TEST-3: source-scan spec failing on `innerHTML`, `bypassSecurityTrust`, `eval`, `console.` in `src/app/auth`, external URLs (SEC-5, SEC-8).
