Verdict: PARTIAL (nginx, real Redis, cross-pod, CI e2e not tested; no open defects)

<!-- Format: short. Keep this document under 400 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

# Security testing: REQ-002 KAN-11: Secure cart and order APIs with JWT and take user from token

Method: real HTTP on random ports, real security chain and decoder, Redis and downstream services faked. No `sdlc env up` (no test_env). Tests: `QaSecurityBlackBoxTest` in cart, order and product (all pass; D2 tests now enabled). Retest of D2 on HEAD c579818: all three classes green.

## Security controls (from docs/design/REQ-002/security.md)
| Control / SEC-n | Test | Expected | Result |
| --- | --- | --- | --- |
| SEC-1 token rules | expired (>60 s), no exp/sub/roles, blank sub, unknown or string role, wrong key, HS384, tampered, alg none/NONE/nOnE, no signature, jku/kid header, malformed; query, form, cookie, other-header tokens; Basic | 401 fixed body, `WWW-Authenticate: Bearer`, no state change | PASS (cart, order, product) |
| SEC-1 skew | 59 s late ok, 80 s late refused | boundary | PASS |
| SEC-2 / BR-1 | `?user=bob`, `X-User` and similar headers, body `user`, cart reply naming bob | only `sub` used (Redis keys, order owner, list) | PASS |
| AC-6 | `/cart/bob`, `/orders/bob`, `..`, `%2e`, case, `//`, `;`, `/api` | never 200, no data | PASS |
| SEC-3 / AC-12 | no token, CUSTOMER, ADMIN, sub `order-service`, authority-like claims, credential as bearer, credential plus any Authorization, query, cookie, case, padding, duplicate header, 14 path variants, 6 other methods | 401/403, stock unchanged; valid credential reserves | PASS |
| SEC-5 | stubs assert credential only to product, Authorization only to cart | pass; 401/403/5xx bodies not relayed | PASS |
| SEC-6 | nginx strips header (config read only) | n/a | NOT TESTED (nginx) |
| SEC-7 | log capture: no token, keys, credential, sub, bad request id | clean | PASS (D2 retest) |
| SEC-8, SEC-10 | read manifest, CI, Dockerfiles: scoped secrets, add-mask, no `set -x`, `USER 10001` | present | PASS (review) |
| SEC-9 | Boot 3.3.13 seen at run time; CVE scan not run (RK-3 accepted) | accepted gap | n/a |
| SEC-11 | Redis purge | n/a | NOT TESTED (real Redis) |

## Attacks tried
| Category | Payload / method | Response | Result |
| --- | --- | --- | --- |
| API1 BOLA, API5 | alice acts on bob (path, query, header, body, order list, ADMIN token) | own data only | PASS |
| API2 auth | forged tokens above; duplicate `Authorization` headers | 401; joined value unparsable | PASS |
| Injection, traversal | path variants, malformed JSON, wrong types, qty overflow, `abc'--` id | 400/404/415 fixed JSON | PASS |
| Mass assignment | extra `user`, `owner`, `orderId` fields | ignored | PASS |
| Data exposure | downstream 500 bodies with secrets, connection failure | `reservation failed`, `cart unavailable`, `Internal server error` | PASS |
| Misconfig | CORS preflight from foreign origin, actuator `env`/`heapdump`, `/error`, Set-Cookie, Server header | 401 or no CORS headers | PASS |
| Limits | none by design | accepted gap | n/a |
| Log leak | `/cart/bob` typed by caller | no WARN line, no path or name in logs (cart, order, product) | PASS (D2 retest) |

## Scanner results
`docs/dev/REQ-002/checks.md`: tests, build, npm audit, secret scan pass; SAST and dependency CVE scan not configured or run (accepted RK-3).

## Defects
- D2 (medium, blocker): VERIFIED. `PageNotFound=OFF` (T23). `/cart/bob`, `/orders/bob`, `/cart/bob-secret-name` with a valid token leave no `No mapping` line, path or user name in captured logs, all three services. D6 (same cause) is a duplicate of D2, so also gone.
- Not tested: nginx, real Redis, cross-pod trust, CI e2e (AC-15 pod Ready, AC-17).
