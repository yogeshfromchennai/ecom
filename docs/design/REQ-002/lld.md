# Detailed technical design: REQ-002 KAN-11: Secure cart and order APIs with JWT and take user from token

<!-- Format: short. Keep this document under 1,200 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

## Modules and responsibilities
Java root: `<svc>-service/src/main/java/com/shopkube/<svc>/`

| Module / file | Responsibility | New/changed |
| --- | --- | --- |
| all: `security/{JwtConfig,SecretRules}` | Decoder and key check, copied from auth `token/JwtConfig` (ADR-0004) | new |
| all: `security/{SecurityConfig,SecurityErrors}` | Deny-by-default chain, JSON 401/403 | new |
| all: `audit/{AuditLog,UsernameHasher,RequestIdFilter}` | JSON events, copied from auth | new |
| all: `ApiExceptionHandler` | api.md error shape | new |
| product: `security/ServiceTokenFilter` | `X-Service-Token` (ADR-0003) | new |
| cart: `CartController` | `/cart/me...` | changed |
| order: `OrderController` | HTTP mapping only | changed |
| order: `CheckoutService`, `CheckoutException` | Checkout sequence, order list | new |
| order: `CartClient`, `ReservationClient` | Downstream calls, error mapping | new |
| order: `Cart`, `CartItem`, `Order` | Records moved from controller | new |
| order: `OrderServiceApplication` | Timeouts, `X-Request-Id` forwarding, credential check | changed |
| all: `pom.xml` | security, oauth2-resource-server, starter-test; parent 3.3.5 to 3.3.13 (as auth) | changed |
| all: `application.properties` | below | changed |
| `frontend/nginx.conf`; three `Dockerfile`s | SEC-6 header strip; SEC-10 non-root | changed |

Properties: `jwt.secret=${JWT_SECRET:}`; `reserve.service-token=${RESERVE_SERVICE_TOKEN:}` (order, product); `downstream.timeout=2s` (order); `spring.web.resources.add-mappings=false`; `server.error.*` and web/security log levels as auth.

## Interfaces
```java
// security
static String SecretRules.problemWith(String setting, String value); // message or null
static String SecretRules.serviceTokenProblem(String token, String jwtSecret); // order, product
JwtConfig(@Value("${jwt.secret:}") String secret, AuditLog audit);    // IllegalStateException
@Bean JwtDecoder jwtDecoder(Clock clock);
@Bean SecurityFilterChain securityFilterChain(HttpSecurity http, SecurityErrors errors);
class SecurityErrors implements AuthenticationEntryPoint, AccessDeniedHandler;
ServiceTokenFilter(String expected); // product, OncePerRequestFilter

// audit: each module has only what it uses
void authRejected(String reason);  void startupRefused(String setting);
void reserveDenied(String username);
void checkout(String username, Outcome o, Long orderId, Integer downstreamStatus, long durationMs);
void cartClearFailed(String username, long orderId, Integer downstreamStatus);

// cart (Jwt is @AuthenticationPrincipal)
Cart get(Jwt jwt);
ResponseEntity<?> add(Jwt jwt, AddItemRequest req);
Cart remove(Jwt jwt, long productId);
Map<String, Boolean> clear(Jwt jwt);

// order
ResponseEntity<Order> OrderController.checkout(Jwt jwt, @RequestHeader("Authorization") String authorization);
List<Order> OrderController.list(Jwt jwt);
Order CheckoutService.checkout(String user, String authorization); // CheckoutException
List<Order> CheckoutService.ordersOf(String user);                 // newest first
Cart CartClient.read(String authorization);                        // CheckoutException
void CartClient.clear(String authorization);                       // RestClientException
void ReservationClient.reserve(long productId, int qty);           // CheckoutException
CheckoutException(Outcome outcome, HttpStatus status, String message, Integer downstreamStatus);
```
`Outcome`: operations.md `checkout` values.

## Main flows
Cart and order requests (AC-1 to AC-6, AC-8):
```mermaid
sequenceDiagram
  participant C as Client
  participant F as Security chain
  participant H as Controller
  C->>F: request
  alt missing or bad token
    F-->>C: 401
  else valid
    F->>H: Jwt
    H-->>C: data of sub only, or 404
  end
```
Checkout (AC-7, AC-9, AC-10, AC-13, AC-14, AC-18, AC-19):
```mermaid
sequenceDiagram
  participant C as Client
  participant O as CheckoutService
  participant K as cart-service
  participant P as product-service
  C->>O: POST /orders/me/checkout
  O->>K: GET /cart/me (Authorization)
  alt 401, failure or empty
    O-->>C: 401, 502 or 400
  end
  loop each item, stop at first failure
    O->>P: reserve (X-Service-Token only)
    alt not 2xx
      O-->>C: 409, 404 or 502
    end
  end
  O->>O: record order
  O->>K: DELETE /cart/me (Authorization)
  Note over O,K: failure is only logged
  O-->>C: 201 Order
```
Reserve (AC-12):
```mermaid
sequenceDiagram
  participant C as Caller
  participant S as Security chain
  participant P as ProductController
  C->>S: POST /products/{id}/reserve
  alt Authorization present
    S-->>C: valid JWT 403, else 401
  else correct X-Service-Token
    S->>P: SERVICE_RESERVE
    P-->>C: 200, 404 or 409
  else
    S-->>C: 401
  end
```

## Algorithms and rules
- **Token (BR-2):** as auth `JwtConfig`: raw UTF-8 key, HS256 only, 60 s skew (`exp`, `nbf`), `exp` present, non-blank `sub`, non-empty `roles` within `CUSTOMER`/`ADMIN`.
- **Secrets (AC-16):** refuse blank, `changeme`, one repeated character or under 32 bytes. Log `startup_refused` and throw, naming the setting, never the value. Service token also: visible ASCII, differs from `JWT_SECRET` (SEC-4).
- **Chain:** stateless; CSRF, logout, request cache off; permit `ERROR` dispatch and `/actuator/health/**`; else authenticated. Product also permits `GET /products`, `/products/*`, and requires `SERVICE_RESERVE` on `POST /products/*/reserve`.
- **Public routes:** `BearerTokenResolver` returns null (ignores `Authorization`).
- **ServiceTokenFilter:** only POST reserve without any `Authorization` header. Compare SHA-256 digests with `MessageDigest.isEqual`; on match set a fresh context. Not a bean (avoids double registration).
- **Identity (BR-1):** `user` = `jwt.getSubject()`, never cart-service's reply.
- **HTTP clients:** `JdkClientHttpRequestFactory`, HTTP/1.1, connect and read timeout, no retry. (`SimpleClientHttpRequestFactory` can resend a POST.) A stalled response body may escape the timeout (accepted).
- **Cart read:** 2xx with non-null `items` only; empty gives 400, null body or `items` 502.

## Error handling
| Source | Response | Log |
| --- | --- | --- |
| no / bad token / bad service token | 401 | `auth_rejected`: `no_credentials` / `bad_token` / `bad_service_token` |
| user JWT on reserve | 403 | `reserve_denied` |
| `HttpMessageNotReadableException`, `MethodArgumentTypeMismatchException` | 400 `Invalid request` | none |
| Spring `ErrorResponse` | 404, 405, 415 per api.md | none |
| other | 500 | exception class |

Type mismatch is no `ErrorResponse`: handle explicitly.

| `CheckoutException` cause | Response | Outcome |
| --- | --- | --- |
| cart 401 | 401 + `WWW-Authenticate` | `token_rejected` |
| cart other failure | 502 `cart unavailable` | `cart_unavailable` |
| cart empty | 400 `cart is empty` | `empty_cart` |
| reserve 409 with `error` string | 409, passed through | `insufficient_stock` |
| reserve 404 with `error` string | 404, passed through | `reservation_failed` |
| reserve 401/403 | 502 `reservation failed` | `service_credential_rejected` |
| reserve other | 502 `reservation failed` | `reservation_failed` |

## Test design
**First:** add only `spring-boot-starter-test`; characterization tests on `{user}` routes pass before production changes, then move to `me` routes, same body assertions.
- Cover every endpoint and error branch.
- Add `@Test` to `RedisPasswordConfigTest`, or JUnit 5 silently skips it.

- Test levels: unit (`SecretRules`, client error mapping); `@SpringBootTest` + MockMvc with real chain and decoder; CI e2e (OPS-6).
- Seams and fixtures, per module:
  - Auth's `TestKeys`, `TestTokens`, `LogCapture`; real tokens, not `jwt()` post-processors.
  - `StubServer` (JDK `HttpServer`) for downstreams: records requests; scripts status, body, delay. `downstream.timeout=200ms`.
  - Cart: `@MockBean StringRedisTemplate` with map-backed `HashOperations`.
  - `@DirtiesContext` per method in order and product.
  - Secrets via `@SpringBootTest(properties=...)`; a test `application.properties` would shadow the main one.
- No token, secret or username in logs (SEC-7).
- Contract tests: every api.md status, body and header; forwarded `Authorization` to cart, only `X-Service-Token` to reserve.
- `TokenCases` (same in three modules): valid; expired 30 s (accepted), 90 s; future `nbf`; bad signature; other key; `alg=none`; HS512; malformed; missing `exp`, `sub`, `roles`; blank `sub`; empty, unknown, mixed, string `roles`.

| AC | Level and module |
| --- | --- |
| 1, 2 | MockMvc cart |
| 3, 4 | MockMvc all three, every route; state and stubs untouched |
| 5, 6 | MockMvc cart, order: alice/bob; old routes, all methods: 404 with token, 401 without |
| 7 to 10 | MockMvc order + stub; e2e for 7 |
| 11, 12 | MockMvc product; `/api` prefix in e2e |
| 13, 14, 18, 19 | MockMvc order + stub: delay, refused connection, single reserve call |
| 15 | MockMvc liveness/readiness; minikube pods Ready |
| 16 | `ApplicationContextRunner` per setting; value absent from message and log |
| 17 | CI e2e |

