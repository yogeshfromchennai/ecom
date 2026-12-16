Verdict: PARTIAL

<!-- Format: short. Keep this document under 400 words. -->

# Functional, integration and regression testing: REQ-002 KAN-11: Secure cart and order APIs with JWT and take user from token

## Environment
- Branch `sdlc/REQ-002`, commit `46003d9`. No `sdlc env up` (no test_env; it would deploy to the shared cluster).
- Instead each service ran as the real Spring Boot app with real HTTP and the real security chain: product (no fakes), cart (fake Redis RESP2 hashes, product stub), order (cart and product stubs that check the forwarded headers). Files below.
- NOT TESTED: nginx and `/api` prefix, Docker, real Redis, minikube, pods Ready, CI e2e, NFR-1 load, a real auth-issued token across services (tokens were hand-signed HS256 with the same rules).

## Functional (acceptance criteria and business rules)
| ID | Result | Evidence |
| --- | --- | --- |
| AC-1, AC-2 | PASS | cart `QaBlackBoxTest`: own/empty cart, add/increment/remove/clear, 404 `unknown product`, 400 `Invalid request` on `{}` |
| AC-3 | PASS | all routes, old and new, 401 + `WWW-Authenticate: Bearer`; Redis unchanged |
| AC-4 | PASS | 15+ bad tokens in all three services (expired, tampered, other key, `alg=none`, HS384, no `exp`/`sub`/roles, unknown role, query token); 30 s past expiry accepted (60 s skew) |
| AC-5, AC-6, BR-1 | PASS | `?user=bob`, body and header naming bob ignored; bob's data unchanged; `/cart/bob`, `/orders/bob` give 404 `Not found` |
| AC-7, AC-8 | PASS | 201 CONFIRMED for the token user; newest first; `[]` for a new user; ADMIN sees only own |
| AC-9, AC-10 | PASS | 400 `cart is empty`, no reserve; 409 `only N left of ..` relayed, cart kept |
| AC-11, AC-15 (probes) | PASS | public list/get and liveness/readiness, even with a stale header |
| AC-12, BR-4 | PASS | no token 401; CUSTOMER/ADMIN/`order-service` user 403 `Forbidden`; bad or extra credentials 401; path variants never reach reserve; stock unchanged |
| AC-13, AC-14, AC-18, AC-19 | PASS | reserve 401/403 gives 502 `reservation failed`; cart 401 gives 401; 5xx, 302, timeout (about 2 s), refused give 502; one reserve only; failed clear gives 201 and a log line |
| AC-16 | PASS | weak, missing, placeholder, equal-to-key values refuse startup in all three; value not in output |
| AC-17, AC-15 (pods Ready) | NOT TESTED | needs CI e2e or minikube; spec Decisions 11:08 accept this as CI/UAT evidence |

## Error states
| Condition | Expected | Actual | Result |
| --- | --- | --- | --- |
| Product 500 on cart read | 500 `Internal server error`, no detail | as expected | PASS |
| Downstream bodies on 5xx | not passed through | not seen in responses or logs | PASS |
| Tokens, key, credential in logs | absent | absent | PASS |

## Integration
| Interaction | Check | Result |
| --- | --- | --- |
| order to cart | shopper's own `Authorization`, no service header | PASS |
| order to product | `X-Service-Token` only, no `Authorization` | PASS |
| cart to Redis | hash per `sub`, deleted on clear | PASS (fake Redis) |

## Regression
| Covers | How | Result |
| --- | --- | --- |
| All modules | `mvnw.cmd -B -ntp -fae test`: BUILD SUCCESS, 0 failures; skips: auth `RedisIntegrationTest` (Docker) and 2 in other QA suites | PASS |
| REQ-001 AC-1 to AC-18 | auth-service suite incl. `QaBlackBoxTest` | PASS |
| Manifest/nginx | read only: secrets wired, `X-Service-Token` stripped on `/api/products` | not run |

## Defects
- None.

Tests added (tagged `REQ-002 AC-n (qa)`): `product-service/src/test/java/com/shopkube/product/QaBlackBoxTest.java`, `cart-service/src/test/java/com/shopkube/cart/QaBlackBoxTest.java`, `order-service/src/test/java/com/shopkube/order/QaBlackBoxTest.java`.
