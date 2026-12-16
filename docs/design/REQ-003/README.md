# Design: REQ-003 KAN-12: Angular login, register and logout UI

<!-- Format: short. Keep this document under 1,000 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

Status: approved · Spec: specs/REQ-003.md · Size: M

## Workstreams
<!-- Which design files this item needs. The architect ticks them; the orchestrator dispatches only those. -->
- [ ] data.md: n/a: no server data; the browser session row exists in `docs/product/data.md`; storage key and shape go in lld.md
- [ ] api.md: n/a: consumes existing contracts only (`docs/design/REQ-001/api.md`, `docs/design/REQ-002/api.md`); client status mapping is in lld.md
- [x] ux.md: UI/UX design
- [ ] operations.md: n/a: no new deployable, config, load or alert; CI test step and `proxy.conf.json` entry are in lld.md; rollout follows `docs/design/REQ-002/operations.md`
- [x] lld.md: detailed technical design and test design
- [x] security.md: threat model and security design

## Context
- One standalone signals component with a "Shopper" box (`frontend/src/app/app.component.ts`); `shop.service.ts` uses `/{user}`. No router, interceptor or tests. Angular 22.3; CI `frontend` job only builds.
- `frontend/nginx.conf` already serves deep links and `/api/auth/`; `proxy.conf.json` lacks `/api/auth` (port 8084).
- Login returns `{token, expiresAt, roles}`, no username; register returns no token (REQ-001 api.md). REQ-002 adds `/cart/me*`, `/orders/me*`.
- Followed as given: D1-D4, BR-3, BR-4.

## Options
### Option A: Angular Router, hand-rolled signals `AuthService` and functional interceptor
- How it works: add `@angular/router`; routes `''` (shop), `login`, `register` (lazy). `AppComponent` becomes a header shell. `AuthService` owns the session (ADR-0005); an interceptor attaches the token and handles 401; `guestGuard` covers AC-18.
- Pros: standard Angular; deep links and `returnUrl` built in; small testable units; matches Jira.
- Cons: router adds bundle size (lazy screens keep it under 100 KB); hand-written session code.
- Effort: M (4-5 days with characterization tests and test runner).

### Option B: No router, view switched by a signal
- How it works: `AppComponent` picks shop, login or register from a `view` signal and parses `location.pathname` by hand.
- Pros: no new runtime package; smallest bundle.
- Cons: re-implements routing, history and return targets (AC-17 risk); harder for REQ-007.
- Effort: M- (less wiring, more edge cases).

### Option C: Option A plus `@auth0/angular-jwt`
- How it works: the library's interceptor attaches tokens by allowed domain and checks expiry.
- Pros: less header code.
- Cons: Angular 22 support unconfirmed; 401, storage and return-target code still custom; extra dependency.
- Effort: M.

## Recommendation
Option A. It meets every AC with first-party packages only, gives direct-URL auth screens (AC-21) and a validated `returnUrl` (AC-17), and sets a pattern REQ-007 can reuse. B moves routing risk into our code; C adds a dependency for little gain.

## High-level design
Only the **frontend** component changes; backend and `nginx.conf` do not.

| Unit (`frontend/src/app/`) | Responsibility | ACs |
| --- | --- | --- |
| `app.component` (shell) | Header: username + Logout, or Log in / Sign up; `<router-outlet>` | 1, 2, 15 |
| `shop/shop.component` (moved from `app.component`) | Products always; cart and orders only with a session, else "Log in" link; "Add to cart" logged out goes to `/login?returnUrl=/`; drops late responses after a session change | 8-10, 16, 20 |
| `shop.service.ts` | `/api/cart/me*`, `/api/orders/me*`; no user argument | 10 |
| `auth/auth.service.ts` | Session signal; login, register-then-login (D4), logout; `sessionStorage` mirror; restore and expiry check | 1-7, 12, 13, 15 |
| `auth/auth.interceptor.ts` | Bearer on same-origin `/api/` except login and register; 401 on non-auth call → one logout and redirect | 11, 13, 14 |
| `auth/return-url.ts` | Allow-list of in-app paths; else `/` | 9, 14, 17 |
| `auth/guest.guard.ts` | `/login`, `/register` with session → `/` | 18 |
| `auth/login.component`, `auth/register.component` | Reactive forms, validators (REQ-001 BR-1, BR-2), single submit, 10 s timeout, messages | 1-7, 19 |
| `main.ts` | `provideRouter`, `provideHttpClient(withInterceptors(...))` | all |

```mermaid
flowchart LR
  U[Browser] --> SH[AppComponent shell]
  SH --> R{Router}
  R -->|/| SC[ShopComponent]
  R -->|/login, /register lazy + guestGuard| LC[Login / Register]
  LC --> AS[AuthService signals]
  SC --> SS[ShopService]
  AS <--> ST[(sessionStorage)]
  SS --> I[authInterceptor]
  AS --> I
  I -->|/api/cart/me, /api/orders/me + Bearer| N[nginx]
  AS -->|/api/auth/login, register, no Bearer| N
  I -->|401| AS
```

Also: `proxy.conf.json` `/api/auth` → 8084; CI adds `npx ng test --watch=false` (ADR-0006); `README.md` note. `docs/architecture/overview.md` marked "(proposed in REQ-003)".

### Technology choices
| Choice | Why | Licence | Alternatives |
| --- | --- | --- | --- |
| `@angular/router` 22.x | Routes, lazy screens, guard, `returnUrl` | MIT (first-party) | Option B |
| `@angular/build:unit-test` + `vitest` + `jsdom` (dev) | First test runner; CLI default since Angular 21 (ADR-0006) | MIT | Karma + Jasmine, Jest |

Versions: those the Angular 22.3 CLI supports; `npm audit` gate must pass.

### Architecture decisions
- ADR-0005: Browser session in a signals `AuthService`, `sessionStorage`, same-origin interceptor (proposed)
- ADR-0006: Angular CLI unit-test builder with Vitest and jsdom (proposed)

## Migration, rollout and compatibility
- Data migration: n/a: no server data; old builds stored nothing.
- Backward compatibility: needs REQ-002 `/me` routes (spec section 8).
- Rollout: build on the REQ-002 branch; merge both together (REQ-002 Q1(b)); hold auto-merge.
- Rollback: revert both together; sessions end when the tab closes.

## Cost and capacity
No new cost or pods. One login request per session; no extra request on restore.

## Traceability
Units per AC: High-level design table. Files:

| ACs | Design file |
| --- | --- |
| AC-1 to AC-9, AC-14, AC-19 | ux.md, lld.md |
| AC-10, AC-18, AC-20, AC-21 | lld.md |
| AC-11 to AC-13, AC-15 to AC-17 | lld.md, security.md |

## Risks
| Risk | Likelihood | Impact | Mitigation |
| --- | --- | --- | --- |
| REQ-002 not merged or changed | medium | high | Build on REQ-002 branch; joint merge; stub contract in tests |
| XSS reads token | low | high | ADR-0005 limits; security.md decides CSP |
| No frontend tests today | certain | medium | Characterization tests first (ADR-0006) |
| Bundle over 100 KB | low | low | Lazy auth screens |
| Vitest version mismatch | low | medium | CLI-supported versions; else Karma (ADR-0006) |

## Decision
Approved by yogeshfromchennai on 2026-12-15 07:42.
