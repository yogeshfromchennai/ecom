# Security design and threat model: REQ-003 KAN-12: Angular login, register and logout UI

<!-- Format: short. Keep this document under 700 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

## Data flow
```mermaid
flowchart LR
  subgraph Untrusted[Browser: untrusted]
    U[User / injected script]
    APP[Angular app: AuthService, interceptor]
    SS[(sessionStorage: token, username, expiresAt)]
    URL[/URL: returnUrl/]
  end
  subgraph Cluster[shopkube, plain HTTP on minikube]
    N[nginx frontend pod: static + gateway]
    A[auth-service]
    CO[cart / order services]
  end
  EV[[Off-origin hosts]]
  U -- "TB1 credentials" --> APP
  URL -- "TB2 untrusted input" --> APP
  APP <--> SS
  APP -- "TB3 login/register, no Bearer" --> N
  APP -- "TB3 /api/cart/me, /orders/me + Bearer" --> N
  N --> A
  N --> CO
  APP -. "never: token off-origin" .-> EV
```

## Threat model (STRIDE)
| Threat | Where | Sev | Mitigation required |
| --- | --- | --- | --- |
| I/E: XSS reads token from `sessionStorage` or memory (A03) | Angular app, nginx | H | SEC-1, SEC-2, SEC-5; 1 h expiry accepted |
| I: token sent to wrong host or to login/register (`//evil`, absolute URL) | interceptor | H | SEC-4 |
| S/E: open redirect via `returnUrl` (A01) | login | H | SEC-6 |
| I: previous user's data shown after logout or user switch | shop component | M | SEC-7 |
| I: password, token or error body in console or logs | all | M | SEC-8 |
| T: tampered or malformed stored session trusted | restore | M | SEC-8 |
| T: clickjacking, MIME sniffing, referrer leak | nginx | M | SEC-1, SEC-3 |
| S: credential guessing (nginx throttle exists, REQ-001 SEC-1); 429 handled by AC-6 | login | M | none new |
| R: no client audit; server logs events (REQ-001, REQ-002) | n/a | L | Accepted |
| D: double submit, retry storms on 401 | forms, interceptor | L | AC-14, AC-19 (tests) |
| E: roles in token used to show UI | AuthService | L | UI hint only; services enforce (REQ-001, REQ-002) |
| T: replay of a stolen token after logout (no revocation) | token | M | Accepted (REQ-001) |
| Session kept by tab restore on shared PC | sessionStorage | L | Accepted: Logout, 1 h expiry |
| Vulnerable or malicious packages (A06, A08) | `package.json` | M | SEC-9 |
| Username enumeration via register 409 | register | L | Accepted: API contract |

OWASP Top 10 covered: A01, A02 (transit), A03, A05 (headers), A06, A07, A08, A09 (SEC-8). API Top 10: API2 (token handling), API8 (headers).

## CSP decision
**nginx sends an enforced Content-Security-Policy** (answers the open question in spec section 6). Reasons: the app has no inline scripts, third-party scripts, fonts or images (checked `frontend/src/index.html`, no external URLs in `frontend/src`), so a strict policy costs nothing, and it is the only control that limits the accepted XSS-reads-token risk. A report-only phase is skipped: there is no report endpoint. Policy:

`default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'`

- `style-src 'unsafe-inline'` is needed because Angular injects component styles as `<style>`. Style injection cannot run script, so this is accepted.
- Production builds inline critical CSS with an `onload` handler on a `<link>`, which `script-src 'self'` blocks and would leave the CSS unapplied. Turn that off (SEC-2) rather than weaken `script-src`.
- Residual: CSP does not stop script already allowed (same-origin) nor reading storage; it blocks injected inline script, off-origin loads and exfiltration via `connect-src`.

## Security design
- Authentication and authorization: UI gating is convenience (BR-1). Access is enforced by the services (REQ-001, REQ-002). Identity is from the login session only (BR-2); the username shown is display only and never used to pick data (`/me` routes). Roles are never trusted for access. Enforced client-side in `frontend/src/app/auth/auth.interceptor.ts`, `return-url.ts`, `guest.guard.ts`.
- Input validation and output encoding: forms validate to REQ-001 BR-1 and BR-2 (UX only; the server is the authority). Server `error` text and usernames render by Angular interpolation only; no `innerHTML`, `bypassSecurityTrust*`, or bound `href`/`src` from data. `returnUrl` is allow-listed (BR-5).
- Secrets and keys: no secret in the bundle or `nginx.conf`. Token only in memory and one `sessionStorage` key; password only in the form control, cleared on failure and after success.
- Sensitive data: HTTPS outside local development (TLS at ingress, as REQ-001). Never in logs, URLs, `localStorage` or cookies (BR-3). Logout and 401 clear memory, storage and panels.
- Audit logging: n/a: no client events; server events per REQ-001 and REQ-002.
- Dependencies: `@angular/router`, `@angular/build` unit-test builder, `vitest`, `jsdom` (dev only, ADR-0006). No `@auth0/angular-jwt`, no CDN. `npm audit --audit-level=high --omit=dev` gate in CI; dev-only packages are not covered by it, so SEC-9 asks for a full audit review.
- Compliance: `docs/product/compliance.md` lists none; username is PII and stays session-scoped; GDPR erasure open (REQ-001 Q8).

## Verdict
**OK with mitigations.** No blocking flaw. Accepted residuals: XSS token exposure for up to 1 h, replay after logout, plain HTTP on minikube.
- SEC-1: Add the CSP above in `frontend/nginx.conf` as a server-level `add_header Content-Security-Policy "..." always;`. Check that no `location` that sets its own `add_header` drops it (nginx does not inherit then); `/api/auth/` and nested locations must still return it. Verify in a browser (or `curl -I`) for `/`, `/login` and one `/api/` response, and that the app loads with no CSP console errors.
- SEC-2: Set `optimization.styles.inlineCritical` to `false` for the production configuration in `frontend/angular.json`. After `npx ng build --configuration production`, the built `index.html` must have no inline `<script>` and no `onload=` attribute (add as a CI step or test).
- SEC-3: Also send `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `Permissions-Policy: camera=(), microphone=(), geolocation=()` and `Cache-Control: no-cache` for `/index.html` (same inheritance caveat as SEC-1).
- SEC-4: The interceptor attaches the token only if the request URL is a relative path starting with `/api/` (not `//`, not absolute, not another scheme, after parsing), excluding exactly `/api/auth/login` and `/api/auth/register`; never when expired. Tests: `//evil.example/api/x`, `https://evil.example/api/x`, `/api/auth/login?x`, `/apix`.
- SEC-5: No `innerHTML`, `bypassSecurityTrust*`, `eval`, dynamic script or third-party script/CDN in `frontend/src`; add a test or lint check that fails on them. Server `error` text is shown by interpolation and cut to a sane length (for example 200 characters).
- SEC-6: `return-url.ts` accepts only an exact allow-list of in-app paths (`/`), rejects `//`, backslashes, schemes, encoded forms, `/login`, `/register`; navigation uses the router (`navigateByUrl`) never `window.location`. Tests per AC-17 including `/\evil.example` and `%2F%2Fevil.example`.
- SEC-7: Logout, 401 and user change clear session, cart, orders and messages; responses started before the change are discarded (AC-16); on 401 only one logout and redirect happen; the failed action is not replayed.
- SEC-8: No `console.*` or error reporting that includes the password, token, headers, request body or the raw `HttpErrorResponse`. Restore from `sessionStorage` validates shape and types (string token of three dot-separated parts under a size cap, string username, numeric or ISO `expiresAt` in the future) and removes the key otherwise; only one key; never `localStorage` or cookies. Test that none are written (AC-12).
- SEC-9: Install router and test tooling at versions the Angular 22.3 CLI supports; commit the lockfile; run `npm audit --audit-level=high --omit=dev` and review `npm audit` (full) output for the dev tools; fix or record any high finding before merge.
