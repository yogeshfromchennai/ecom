# Detailed technical design: REQ-003 KAN-12: Angular login, register and logout UI

<!-- Format: short. Keep this document under 1,200 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

Frontend only. Paths are under `frontend/` unless stated. Contracts: `docs/design/REQ-001/api.md`, `docs/design/REQ-002/api.md`. Decisions: ADR-0005, ADR-0006, D1-D4.

## Modules and responsibilities
| Module / file | Responsibility | New or changed |
| --- | --- | --- |
| `src/main.ts` | `provideRouter(routes, withComponentInputBinding())`, `provideHttpClient(withInterceptors([authInterceptor]))` | changed |
| `src/app/app.routes.ts` | `''` Shop (eager), `login`, `register` (`loadComponent`, `canActivate: [guestGuard]`, route titles), `**` to `''` | new |
| `src/app/app.component.*` | Header shell only: username (`title` = full) + Logout, or Log in / Sign up; `<router-outlet>` | changed |
| `src/app/shop/shop.component.*` | Today's products, cart, orders, checkout, moved from `app.component`; "Shopper" input removed; logged-out panels show a "Log in" link; resets on session change | new (moved) |
| `src/app/shop.service.ts` | `/api/cart/me*`, `/api/orders/me*`, no user argument (AC-10); drops `enc` | changed |
| `src/app/auth/auth.service.ts` | Session signal, login, register, logout, expiry, storage mirror, 401 handling | new |
| `src/app/auth/auth.interceptor.ts` | Bearer on same-origin `/api/` except login or register; 401 handling | new |
| `src/app/auth/return-url.ts` | `safeReturnUrl` allow-list (BR-5) | new |
| `src/app/auth/auth-messages.ts` | `describeAuthError`, `describeShopError`, notice texts (the status mapping below) | new |
| `src/app/auth/credential-validators.ts` | Register username and password validators (BR-6) | new |
| `src/app/auth/guest.guard.ts` | Logged in: `UrlTree` to `/` (AC-18) | new |
| `src/app/auth/login.component.*`, `register.component.*` | Reactive forms, single submit, 10 s timeout, messages, focus (ux.md) | new |
| `src/styles.css` | `.field`, `.field-error`, `.notice`, darker input border, focus ring (ux.md) | changed |
| `src/**/*.spec.ts`, `src/testing/fixtures.ts` | Tests and builders | new |
| `angular.json`, `package.json`, `package-lock.json` | `test` target `@angular/build:unit-test` (runner vitest); dev deps `vitest`, `jsdom`, plus `@angular/router` runtime | changed |
| `proxy.conf.json` | Add `"/api/auth": { "target": "http://localhost:8084", "pathRewrite": { "^/api": "" } }` | changed |
| `.github/workflows/ci-cd.yml` | In job `frontend`, add `- run: npx ng test --watch=false` between `npm install` and `ng build` | changed |
| `README.md` | Local-run note: auth-service on 8084, test command | changed |

## Interfaces
Session storage: `sessionStorage` key `shopkube.session`, value JSON `{"token": string, "username": string (lower-case), "expiresAt": ISO-8601 UTC string, "roles": string[]}`. Nothing else is stored; never the password (BR-3).

```ts
interface Session { token: string; username: string; expiresAt: string; roles: string[] }
type RegisterOutcome = 'logged-in' | 'login-failed';

class AuthService {                       // providedIn: 'root'
  readonly session: Signal<Session | null>;
  readonly isLoggedIn: Signal<boolean>;
  readonly username: Signal<string | null>;
  readonly epoch: Signal<number>;         // +1 on every login, logout, expiry (AC-16)
  login(username: string, password: string): Observable<Session>;       // errors: HttpErrorResponse | TimeoutError
  register(username: string, password: string): Observable<RegisterOutcome>; // register errors propagate; login failure after 201 maps to 'login-failed'
  logout(): void;                         // clears memory and storage, +epoch; no navigation
  tokenForRequest(): string | null;       // null when no session or past expiresAt; does not clear
  handleUnauthorized(): void;             // no-op without a held session; else clear, navigate once to /login
}
const authInterceptor: HttpInterceptorFn;
const guestGuard: CanActivateFn;
function safeReturnUrl(raw: unknown): string;               // '/' unless allow-listed
function describeAuthError(e: unknown, action: 'login' | 'register'): string;
function describeShopError(e: unknown): string;
```
Login and register components: `returnUrl = input<string>()` and `reason = input<string>()` (route binding); `pending = signal(false)`, `serverError = signal<string | null>(null)`, `submit(): void`.

## Main flows
```mermaid
sequenceDiagram
  participant U as User
  participant RC as RegisterComponent
  participant AS as AuthService
  participant API as /api/auth
  U->>RC: submit valid form
  RC->>AS: register(u, p)  (pending=true)
  AS->>API: POST register (no Bearer)
  alt 400 / 409 / 429 / 503 / no reply
    API-->>RC: error, describeAuthError, stay, pending=false
  else 201
    AS->>API: POST login (lower-cased username)
    alt 200
      API-->>AS: token, expiresAt, roles
      AS-->>RC: logged-in, store session, navigate '/'
    else any failure
      AS-->>RC: login-failed, navigate /login?reason=registered
    end
  end
```
```mermaid
sequenceDiagram
  participant S as ShopComponent
  participant I as authInterceptor
  participant AS as AuthService
  participant API as /api/cart/me
  S->>I: GET (several in parallel)
  I->>AS: tokenForRequest()
  I->>API: Authorization Bearer
  API-->>I: 401 (each)
  I->>AS: handleUnauthorized()
  Note over AS: first call: clear session, navigate /login?returnUrl=safe&reason=expired. Later calls: no-op, session is null
  AS-->>S: session null, effect clears cart, orders, message
```
Logged out, "Add to cart" navigates to `/login?returnUrl=/` with no request (AC-9). Login success navigates to `safeReturnUrl(returnUrl)`.

## Algorithms and rules
- Restore (constructor): read key in try/catch; accept only a well-formed object with non-empty `token`, string `username`, parsable `expiresAt` in the future, string array `roles`; else remove the key (AC-13). Write and remove also in try/catch: on failure keep memory only (spec section 3).
- Expiry uses `Date.now()` against `Date.parse(expiresAt)`; checked at restore and in `tokenForRequest`. An expired session still held in memory sends no token, the API answers 401, and `handleUnauthorized` ends it as AC-14.
- Interceptor attaches only if `req.url` starts with `/api/` (not `//`) and is not `/api/auth/login` or `/api/auth/register` (BR-4). 401 handling runs only for the same non-auth set, so login 401 never expires a session (AC-3). The error is always rethrown; the failed action is not replayed (AC-14).
- `handleUnauthorized` return target: `safeReturnUrl(router.url)`; query `reason` is only `expired` or `registered`, mapped to fixed notice texts, never echoed.
- `safeReturnUrl`: take the text before `?` or `#`; return it only if exactly in `KNOWN_PATHS = ['/']` (so `/login`, `/register`, `//x`, `https:`, `javascript:` and unknown paths give `/`); the query is dropped (BR-5, AC-17).
- Username is lower-cased when stored (BR-2); the request sends it as typed. Not trimmed (API rejects spaces).
- AC-16: ShopComponent reads `auth.epoch()` before each cart or order request and discards the response if it changed. An `effect` on `auth.session` resets cart, orders and message on logout and loads them on login.
- Double submit (AC-19): `submit()` returns at once if `pending()`; button gets `aria-disabled` and the pending label. Requests use `timeout(10000)`.
- Validators: username `^[A-Za-z0-9._-]{3,32}$`; password 8-72 chars with `[A-Za-z]` and `\d` (BR-6). Length counts characters; multi-byte over 72 bytes gets the API's 400 (AC-5).

## Error handling
Component catches `HttpErrorResponse` or `TimeoutError` from the service and shows `describeAuthError`; the interceptor only handles 401. A text from the body is used only if `typeof e.error?.error === 'string'`, so nginx HTML for 502 or 504 never shows. Nothing is logged: no passwords, tokens, headers or bodies (BR-3); no `console.*` in auth code.

| Source | Status | Message |
| --- | --- | --- |
| Login | 401 | `Invalid username or password` (fixed, AC-3) |
| Login, register | 400, 409, 429, 503 | body `error` text (AC-5, AC-6) |
| Login, register | other 4xx or 5xx, no string `error` | `Backend error (<status>)` |
| Login, register | 0 (no reply), timeout | `Backend error (0)` |
| Register 201, login fails | any | notice `Account created. Please log in.` (AC-7) |
| Non-auth `/api/` call | 401 | session ended, notice `Your session has expired. Please log in again.` (AC-14) |
| Cart, order calls | 400, 404, 409, 502 | body `error`, else `Backend error (<status>)`; session kept (AC-20) |

Form field messages: spec section 4 table. On failed login the password control is reset, the username kept (AC-3).

## Test design
- Test levels: unit (pure functions, validators, `AuthService`, interceptor, guard) and component (TestBed with `HttpTestingController` and `RouterTestingHarness`); no end-to-end here. AC-21 by CI; real backend contract by UAT 1 to 3.
- Order: T1 adds the test runner (ADR-0006) and characterization tests of today's `AppComponent` cart, checkout, orders and error text against `/{user}` routes; they are then moved to `ShopComponent` and `/me` routes.
- Seams and fixtures: HTTP by `provideHttpClientTesting`; clock by vitest fake timers (`vi.setSystemTime`), including the 10 s timeout and expiry; `sessionStorage` cleared in `beforeEach` and spied for the "throws" case; builders `aSession()`, `aLoginResponse()`, `aCart()` in `src/testing/fixtures.ts`; router by `provideRouter` with test routes. No test uses the network.
- Contract tests: stubs reuse the example bodies and error strings of REQ-001 api.md and REQ-002 api.md (URL, method, body, headers, status to message); a table-driven test covers every row of the Error handling table, including an HTML body on 502.
- Storage assertions: `localStorage` and `document.cookie` stay empty (AC-12); the stored JSON has exactly the four keys.

| AC | Level |
| --- | --- |
| 1, 2, 3, 5, 6, 7 | component (Login, Register with `AuthService` over HTTP stubs) |
| 4, 19 | component (validators, no request, single request) |
| 8, 9, 10, 16, 20 | component (Shop) and service (`shop.service` URLs) |
| 11, 13, 14 | interceptor and `AuthService` unit |
| 12, 15 | `AuthService` unit plus Shop component |
| 17 | unit (`safeReturnUrl`, listed crafted inputs) |
| 18 | guard unit |
| 21 | CI `frontend` job (tests and `ng build`); direct URL by UAT |

## Conflicts and notes
- Spec AC-13 "next API call": handled as above (token omitted, 401, AC-14), so it needs REQ-002 services to answer 401.
- `describeShopError` keeps today's wording but now ignores non-string `error` bodies.
