Verdict: PARTIAL

<!-- Format: short. Keep this document under 400 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

# UI, UX and accessibility testing: REQ-001 KAN-10: Create auth-service with register, login and JWT issuing

**No browser testing was done.** REQ-001 has no screens of its own (spec section 4, no `ux.md`, no `api/auth` calls in `frontend/src`). T20 did upgrade the existing storefront from Angular 18 to 22, so that page needs a regression run, which is blocked.

## Blocking
| Refused or failed | Effect |
| --- | --- |
| Refused: `npx --prefix C:/Users/yoges/AppData/Local/Temp/qa-ui-req001 playwright install chromium firefox webkit` | No browsers, so no screenshots, axe, journeys or timings |
| Refused: `npm --prefix /c/Users/yoges/code/ecom/frontend run build` | No production build |
| `sdlc env up qa-ui-tester --port 8106` | Backend `run` is `deploy.ps1`: it stopped at its preflight (Secret `redis-auth` missing), before build or apply |
| `sdlc env down qa-ui-tester` fails on Windows (`os.killpg` missing) | `ng serve` on 8206 may still run (PIDs 24220, 24064) |

## Environment
- Branch `sdlc/REQ-001`. Only `ng serve` on 8206 built and started (its log); no page was loaded. Browsers and viewports: none.

## UI, journeys, loading, error states
n/a: not run (see Blocking). No new screens or auth journeys exist.

## Accessibility
Not tested. Read from `app.component.html`, unconfirmed in a browser, unchanged by T20, so not recorded as defects:
- Cart remove button is only "✕": no meaningful accessible name.
- Cart and checkout message has no live region, so it is likely not announced.
- No loading state: "Cart is empty." and "No orders yet." show while requests are pending.

## Compatibility
| Target | How tested | Result |
| --- | --- | --- |
| Chromium / Firefox / WebKit | none | Not run |
| Mobile / tablet / desktop viewports | none | Not run |
| Real iOS/Android devices | n/a: spec names no targets | - |

## For a person
- Run the storefront on Angular 22: list products, change shopper, add, remove, checkout, API error message; keyboard only and an axe scan; phone and desktop widths.
- Prior evidence only for T20: typecheck, build and audit passed (`docs/dev/REQ-001/verification.md` check 1d).
- Stop leftovers: `taskkill /PID 24064 /T /F` (check PID first), then delete `.sdlc/run/envs/qa-ui-tester.json`.
- Set `test_env` in `sdlc.config.yaml` so `sdlc env up` does not run `deploy.ps1`.

## Defects
- None recorded: nothing confirmed.
