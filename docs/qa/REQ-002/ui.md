Verdict: PARTIAL

<!-- Format: short. Keep this document under 400 words. -->

# UI, UX and accessibility testing: REQ-002 KAN-11: Secure cart and order APIs with JWT and take user from token

## Environment
- Branch `sdlc/REQ-002`. No ux.md exists: design README says "n/a: API only; the UI is REQ-003" (spec section 4, Q1 a).
- No browser run: no real backend (`sdlc env up` forbidden, would deploy to the shared cluster). No Playwright run with mocks either. The frontend has no login or token code to exercise, so mocked runs would only show the failures already visible in the source.
- Evidence is static review of `frontend/src/app/shop.service.ts` and `app.component.ts`. Nothing was started, so nothing needed stopping.

## UI
n/a: REQ-002 changes no screens (only `frontend/nginx.conf` strips `X-Service-Token`). Visual checks not done.

## UX and user journeys
| Journey | Steps | Expected | Result |
| --- | --- | --- | --- |
| Shop with token | Log in, add to cart, checkout | `Authorization: Bearer` on cart and order calls | NOT TESTED: no login in the UI (REQ-003) |
| Client sends no user id | Inspect calls | Only `me` routes | FAIL (known, R3): `shop.service.ts` calls `/api/cart/{user}` and `/api/orders/{user}` with a typed name (default `alice`); no `Authorization` header or interceptor |
| 401 redirect to login | Cart or order call returns 401 | Redirect to login | FAIL (known, R3): no login route and no 401 handling |
| Real-backend flows | Any journey against the deployed API | Works | NOT TESTED |

## Page loading and responsiveness
n/a: no UI change. Not measured.

## Error states
| Screen | Simulated condition | Shown to the user | Retry works | Result |
| --- | --- | --- | --- | --- |
| Cart, orders | 404 on removed `{user}` routes, or 401 | Code reads `e.error?.error`, else "Backend error (status)". The API's `{"error":"Not found"}` or `{"error":"Unauthorized"}` would show as text, with no way to sign in | n/a | NOT TESTED in browser; static read only |

## Accessibility
n/a: no UI change; axe, keyboard and screen-reader checks not run. The spec states "Accessibility: n/a: API only".

## Compatibility
| Target | How tested | Result |
| --- | --- | --- |
| Chromium / Firefox / WebKit | not run | NOT TESTED |
| Mobile / tablet / desktop viewports | not run | NOT TESTED |
| Real devices, WebViews, OS versions | — | listed for a person |

## Defects
- None recorded. The broken cart, checkout and orders UI is a known, accepted consequence of REQ-002 (spec R3, Q1 a). REQ-003 must add login, a bearer interceptor, `me` routes, 401 handling with redirect to login, and then a UI retest including axe and keyboard checks.
