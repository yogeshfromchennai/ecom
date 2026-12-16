Verdict: PARTIAL

<!-- Format: short. Keep this document under 400 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

# Exploratory and compatibility testing: REQ-002 KAN-11: Secure cart and order APIs with JWT and take user from token

Method: in-process Spring Boot (random port), real HTTP, real clock; Redis faked (stateful), product and cart as local stand-ins. No `sdlc env up` (no test_env). Tests: `cart-service/.../QaExploratoryTest.java` (5, pass), `order-service/.../QaExploratoryTest.java` (10, pass); new, uncommitted.

## Charters
| Charter | What was tried | Found |
| --- | --- | --- |
| Malformed headers and tokens (BR-2, AC-3, AC-4) | Bare/empty/Basic/raw/double-space/long Bearer, query token, forged key, `alg=none`, swapped payload, no exp/sub/role, lowercase role, service credential as bearer | All 401 `Unauthorized`; skew 30 s ok; lowercase `bearer` accepted (legal). Duplicate headers: D5 |
| Token reuse and subjects (BR-1, AC-5, AC-6) | alice/bob/ADMIN, `?user=`, `X-User`, body user, odd subs (case, space, unicode, emoji, `../bob`), old routes all methods | Isolated; owner always `sub`; old routes 404 |
| Concurrency (AC-7, AC-8) | 40 parallel checkouts, 50 parallel cart adds | 40 unique order ids, all listed; 50 adds counted exactly; forwarded headers correct |
| Odd payloads and paths (AC-2) | ~25 bodies, 5 content types, path ids, 23 path variants x2 methods, 8 HTTP methods | No leak without token; D3, D4, D6 |
| Downstream failures (AC-13, AC-18, AC-19) | cart replies: junk, empty, null, 302/304/403/404/429/500, huge qty; 3.5 s delay on cart and reserve | 502 in about 2.0 s, one reserve call, no order, no body leak |

## Compatibility
| Target | Check | Result |
| --- | --- | --- |
| Java 21 `HttpClient` (HTTP/1.1, UTF-8) | all charters | OK |
| Content types | JSON, text, XML, form, none, charset variants | 415 `Unsupported media type` JSON; checkout ignores body |
| Probes with stale `Authorization` | health, liveness, readiness | 200 |
| curl, other clients, old-route clients, nginx path | n/a | NOT TESTED |
| product-service reserve (AC-12), service credential | covered by existing tests only | NOT TESTED here |
| Real Redis, real cross-service chain, AC-15 Ready, AC-17 | no cluster | NOT TESTED |

## Defects
- D3 (low): cart quantity overflow gives 500 and breaks reads until cart cleared.
- D4 (low): `/error` with token 500; `;` path and encoded slash give non-contract bodies.
- D5 (low): duplicate `Authorization`: forwarded value differs from the authenticated one.
- D6 (low): PageNotFound logs raw user name from old-route paths.

No blocker found. PARTIAL because of the NOT TESTED items.
