# ADR-0005: Hold the browser session as a bearer JWT in an Angular signals AuthService with sessionStorage and a same-origin interceptor

Status: accepted (2026-12-15 07:42, yogeshfromchennai) · Date: 2026-12-15 · Work item: REQ-003
<!-- Status: proposed → accepted (set by Agentic SDLC when the design gate is approved) → superseded by ADR-nnnn -->

## Context
- auth-service returns `{token, expiresAt, roles}` from login and no username; register returns no token (`docs/design/REQ-001/api.md`). Tokens are HS256, 1 h, not revocable (ADR-0001).
- cart and order services require `Authorization: Bearer` on `/me` routes (REQ-002, ADR-0004). No cookies or CSRF protection exist in any service.
- `specs/REQ-003.md` BR-3, BR-4 fix the storage: memory plus `sessionStorage`, never `localStorage`, cookies, URLs or logs; token only on same-origin `/api/`, not on login or register.
- The frontend is one standalone Angular 22 component with signals (`frontend/src/app/app.component.ts`); REQ-007 (admin UI) will reuse whatever pattern is set here.

## Decision drivers
- Fixed by the spec: storage location and attachment rules.
- One place that owns the session, readable by templates as signals.
- No backend change in this item.

## Options considered
### Option 1: Signals `AuthService` + functional `HttpInterceptorFn` + `sessionStorage`
`AuthService` holds `session` as a signal (token, username from the login form lower-cased, expiresAt), mirrors it to one `sessionStorage` key, restores and validates it at startup, and clears it on logout, expiry or 401. An interceptor adds the header only to relative `/api/` URLs outside `/api/auth/login|register`, and turns a 401 into one logout and redirect.
- Pros: matches the spec and the existing signals style; no dependency; easy to unit-test with `HttpTestingController`.
- Cons: token readable by injected script (XSS trade-off accepted in spec section 6); the pattern is hand-rolled.

### Option 2: Same, with `@auth0/angular-jwt` for attachment and expiry checks
- Pros: ready-made `allowedDomains`, `disallowedRoutes`, expiry decode.
- Cons: a third-party dependency whose Angular 22 peer support must be confirmed; still needs custom 401, return-target and storage code; little saved.

### Option 3: HttpOnly cookie set by a backend endpoint
- Pros: token not readable by script.
- Cons: needs auth-service and nginx changes and CSRF protection; breaks BR-3 and the "no backend change" scope. Rejected for this item; candidate follow-up.

## Decision
We will use Option 1: a signals `AuthService` that owns the session in memory and `sessionStorage`, and a functional interceptor that attaches the token only to same-origin `/api/` calls (not login or register) and handles 401 once.

## Consequences
- Easier: REQ-007 and later screens reuse `AuthService` (roles are kept for them) and the interceptor.
- Harder: XSS would expose a live token for up to 1 h; no third-party scripts, `innerHTML` or `bypassSecurityTrust*` (security.md of REQ-003 decides on a CSP).
- Follow-up: revisit Option 3 together with token revocation or refresh (REQ-001 known issue).
