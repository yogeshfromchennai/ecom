# Detailed technical design: REQ-001 KAN-10: Create auth-service with register, login and JWT issuing

<!-- Format: short. Keep this document under 1,200 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

Base: README Option A, ADR-0001/0002, data.md, api.md, operations.md. Package root `com.shopkube.auth`; the cart-service pattern (Boot 3.3.5, Java 21, `finalName app`, `${ENV:default}` properties) is copied.

## Modules and responsibilities
| File (under `auth-service/src/main/java/com/shopkube/auth/`) | Responsibility | New/changed |
| --- | --- | --- |
| `AuthServiceApplication` | Boot entry, `Clock` bean (`systemUTC`) | new |
| `AuthProperties` | `@ConfigurationProperties("auth")`: jwt secret and ttl, bcrypt cost, admin creds, redacted `toString` | new |
| `user/Role`, `user/User` | Enum `CUSTOMER, ADMIN`; record `User(username, passwordHash, roles, createdAt)`, `toString` omits hash | new |
| `user/CredentialRules` | Pure BR-1/BR-2 checks and username normalisation | new |
| `user/PasswordHasher` | BCrypt `hash`, `matches`, `matchesDummy`; timer `auth.bcrypt` | new |
| `user/UserStore`, `user/RedisUserStore` | Port and Redis adapter (`auth:user:<u>`, JSON, `SET NX`); maps Redis errors to `StoreUnavailableException` | new |
| `user/UserService` | `register`, `login`, `seedAdmin`; no HTTP types | new |
| `user/AdminSeeder` | `ApplicationRunner` calling `seedAdmin`, scheduled retry while Redis is down (AC-12, AC-14) | new |
| `token/JwtConfig` | Builds HS256 key from `JWT_SECRET` (fails startup, AC-13), `JwtEncoder`, `JwtDecoder` with validators | new |
| `token/TokenService` | `issue(User)` returns `IssuedToken` | new |
| `web/AuthController` | Three endpoints, DTO records | new |
| `web/SecurityConfig` | Stateless chain, JSON 401 entry point, bearer only on `/auth/me`; permits `/actuator/health/**` and `/actuator/metrics/**`, denies all other paths | new |
| `web/ApiExceptionHandler` | `@RestControllerAdvice`, one `{"error"}` shape | new |
| `web/RequestIdFilter`, `web/BodySizeLimitFilter` | MDC request id; 1 KB cap with JSON 413 | new |
| `audit/AuthAudit` | One JSON log line plus Micrometer counter per event | new |
| `pom.xml`, `Dockerfile`, `application.properties`, `.env.example` | Deps: web, actuator, security, oauth2-resource-server, data-redis; test: starter-test, spring-security-test, Testcontainers | new |
| root `pom.xml`, `deploy.ps1`, `ci-cd.yml`, `k8s/shopkube.yaml`, `frontend/nginx.conf`, `cart-service/.../application.properties` | Per operations.md OPS-1 to OPS-4 | changed |

`spring-boot-starter-validation` (README table) is **not** added: exact per-case messages and check order (api.md) are simpler as plain code in `CredentialRules`, so the dependency would be unused.

## Interfaces
```java
// user
record Credentials(String username, String password) {}            // toString redacts password (BR-5)
interface UserStore {
  boolean createIfAbsent(User u);          // true = created; throws StoreUnavailableException
  Optional<User> find(String username);    // throws StoreUnavailableException
}
final class CredentialRules {
  static String normalise(String raw);                 // trim NOT applied; toLowerCase(Locale.ROOT); null stays null
  static void requireValidUsername(String normalised); // throws InvalidUsernameException
  static void requireValidPassword(String raw);        // 8-72 chars, <=72 UTF-8 bytes, letter and digit; throws InvalidPasswordException
}
class UserService {
  UserView register(Credentials c);        // InvalidUsername/InvalidPassword/UsernameTaken/StoreUnavailable
  User login(Credentials c);               // InvalidCredentialsException/StoreUnavailable
  SeedOutcome seedAdmin(String user, String pw); // CREATED|SKIPPED|NOT_CONFIGURED|UNAVAILABLE; throws on BR-1/BR-2 breach
}
class PasswordHasher { String hash(String raw); boolean matches(String raw, String hash); void matchesDummy(); }
// token
record IssuedToken(String token, Instant expiresAt, List<String> roles) {}
class TokenService { IssuedToken issue(User u); }   // claims sub, roles, iat, exp = iat+ttl; expiresAt truncated to seconds (BR-6)
// web (JSON: camelCase)
record UserView(String username, List<String> roles) {}
record LoginResponse(String token, Instant expiresAt, List<String> roles) {}
```
Endpoints as api.md: `POST /auth/register` (`consumes = application/json`, 201 + `Cache-Control: no-store`), `POST /auth/login` (200), `GET /auth/me` (`@AuthenticationPrincipal Jwt`; returns `sub` and `roles` claim, no Redis).

## Main flows
```mermaid
sequenceDiagram
  participant C as Client
  participant F as Filters (RequestId, BodySize, Security)
  participant A as AuthController
  participant U as UserService
  participant S as UserStore (Redis)
  C->>F: POST /auth/register
  F->>A: ok (or 413 / 415)
  A->>U: register(credentials)
  U->>U: normalise, validate username then password (400 on fail)
  U->>U: hash(password)
  U->>S: createIfAbsent(user) SET NX
  alt created
    S-->>U: true
    U-->>C: 201 UserView CUSTOMER
  else key exists
    S-->>U: false
    U-->>C: 409 Username already taken
  else Redis error or 2 s timeout
    S-->>U: StoreUnavailableException
    U-->>C: 503 Service unavailable
  end
```
```mermaid
sequenceDiagram
  participant C as Client
  participant A as AuthController
  participant U as UserService
  participant S as UserStore
  participant T as TokenService
  C->>A: POST /auth/login
  A->>A: AuthController: missing username or password gives 400 Invalid request
  A->>U: login(credentials)
  U->>U: normalise
  alt username fails BR-1 charset or password over 72 bytes
    U->>U: matchesDummy()
  else
    U->>S: find(username)
    alt found and matches(password, hash)
      U->>T: issue(user)
      T-->>C: 200 token, expiresAt, roles
    else not found
      U->>U: matchesDummy()
    end
  end
  U-->>C: 401 Invalid username or password (same code path for every failure)
```
`/auth/me`: `BearerTokenAuthenticationFilter` decodes (HS256 only, `exp`, `sub`, `roles` required) then controller maps claims; any `JwtException` or missing header goes to the entry point: 401 `Unauthorized` plus fixed `WWW-Authenticate: Bearer` (no error detail).

## Algorithms and rules
- BR-1: normalise with `toLowerCase(Locale.ROOT)` first, then `^[a-z0-9._-]{3,32}$`; the same normalised value is the key suffix and the JWT `sub`. Login applies the charset only to skip the lookup, never to change the answer.
- BR-2: password is never trimmed. Over-72 input is rejected before hashing. The 72 UTF-8 byte cap is added because BCrypt truncates bytes, not characters; same 400 message. Letter/digit via `Character.isLetter/isDigit`.
- BR-3: `register` builds `User` with `Set.of(CUSTOMER)`; `Credentials` has no roles field, so unknown JSON is ignored.
- BR-4: both failure paths run exactly one BCrypt verification at the same cost; `dummyHash` is created once in `PasswordHasher` from a random value at startup. Tests assert identical responses, not timing.
- BR-6: `iat = clock.instant()` truncated to seconds, `exp = iat + ttl`; `expiresAt` is that same `Instant`. Decoder skew 60 s via `JwtTimestampValidator` using the injected clock, plus a validator requiring `exp`, non-blank `sub`, non-empty `roles` limited to `CUSTOMER`/`ADMIN` (SEC-2). Both `JwtEncoder` (JWS header `HS256`) and `JwtDecoder` (`macAlgorithm(HS256)`) are pinned to HS256.
- BR-7 / AC-13 / SEC-2: `JWT_SECRET` is used as its raw UTF-8 bytes; under 32 bytes, blank, a placeholder (`changeme`, case-insensitive, or a value of one repeated character) throws `IllegalStateException("JWT_SECRET must be set and at least 32 bytes")` (placeholders get a distinct `IllegalStateException("JWT_SECRET must not be a placeholder value")`; neither echoes the key) from `JwtConfig` after one `startup_refused` log. `BCRYPT_COST` outside 10-12 also refuses to start.
- Concurrency (AC-18): only `setIfAbsent`; no read-then-write anywhere. `Boolean` null (pipeline) counts as failure and throws `StoreUnavailableException`.
- Seed (AC-12, AC-14): both vars blank or one missing returns `NOT_CONFIGURED` plus one WARN. Present: validate BR-1/BR-2 (throw, startup fails), `createIfAbsent` with `ADMIN`; false returns `SKIPPED`, plus WARN `conflict` if the existing user lacks `ADMIN`. Never overwrites. Redis down returns `UNAVAILABLE` plus WARN, startup continues and `AdminSeeder` retries every `ADMIN_SEED_RETRY_MS` (default 10 s) until another outcome, so no restart is needed (AC-12).
- Strict JSON: Jackson customizer fails numeric/boolean to String coercion so `{"username":123}` is 400 (api.md "wrong field types").

## Error handling
| Layer | Catches | Result |
| --- | --- | --- |
| `RedisUserStore` | `RedisConnectionFailureException`, `QueryTimeoutException`, other `DataAccessException`, JSON read failure | `StoreUnavailableException` (log `store_error`, class only, `auth.store.errors`) |
| `BodySizeLimitFilter` | `Content-Length` over 1024, or a wrapped stream that throws `RequestTooLargeException` after 1024 bytes | 413 `Request too large` (JSON written directly; advice also maps the exception when Jackson wraps it) |
| `SecurityConfig` entry point / denied handler | bad or missing bearer on `/auth/me` | 401 `Unauthorized`; log `me_rejected` |
| `ApiExceptionHandler` | validation 400 (fixed message), `HttpMessageNotReadable` 400 `Invalid request`, `UsernameTaken` 409, `InvalidCredentials` 401, `StoreUnavailable` 503, unsupported media 415, method 405, `NoResourceFoundException` 404, `Exception` 500 | mapped per api.md; messages are constants |

- Never log or echo `getMessage()` of Jackson or request exceptions (they quote input): log exception class only. `server.error.include-message=never`, `include-stacktrace=never`.
- Ordering of the chain: `RequestIdFilter`, `BodySizeLimitFilter`, then Spring Security. The bearer resolver returns a token only for `/auth/me`, so a stale header on login or register is ignored.
- `AuthAudit` is called by `UserService` and the handlers, never by code holding a plaintext password. Username hash (SEC-8) is HMAC-SHA256 truncated to 12 hex chars, keyed by `HmacSHA256(JWT_SECRET bytes, "audit-v1")`, not plain SHA-256. Input is the lower-cased (normalised) username as UTF-8; the key is derived once in `AuthAudit`, never logged. Rotating `JWT_SECRET` changes every `usernameHash`.

## Conflicts reconciled between workstream files
| Topic | operations.md vs api.md | Decision |
| --- | --- | --- |
| Readiness and Redis | api.md: readiness "may report down"; operations.md: stays up | **Stays up.** Readiness group is `readinessState` only (`management.endpoint.health.group.readiness.include=readinessState`; no Redis indicator). With one replica, a down probe would turn the specified JSON 503 into an nginx 502 and also break `/auth/me`. Redis health is not part of any probe. |
| Body cap | OPS-5 uses `server.tomcat.max-http-form-post-size`; api.md wants 413 | That property only limits form posts, not JSON. Enforcement is `BodySizeLimitFilter` (app, JSON 413). nginx `client_max_body_size 1k` in `location /api/auth` stays as the outer cap; valid bodies are about 100-150 B so it never blocks a legal call. nginx's own 413 is HTML: add `error_page 413 @auth413` returning `{"error":"Request too large"}` as `application/json` (OPS-3). |
| nginx proxy | api.md: `proxy_pass http://auth-service:8080/auth/`; OPS-3: rewrite pattern | Use OPS-3 (same as the existing three locations): `rewrite ^/api(/.*)$ $1 break; proxy_pass http://auth-service:8080;`. |
| Request id | OPS-7 says nginx sets `X-Request-Id`; current `nginx.conf` does not | `RequestIdFilter` generates a UUID when the header is absent or not `[A-Za-z0-9-]{1,64}`; no nginx change. |

## Test design
- Levels: unit (JUnit 5, no Spring): `CredentialRules`, `PasswordHasher`, `UserService`, `TokenService`, `AdminSeeder`. Web (`@WebMvcTest` + `@Import(SecurityConfig, JwtConfig)`, `UserService` mocked or in-memory store): HTTP contract, exact bodies, headers, security chain. Integration (`@SpringBootTest` + Testcontainers `redis:7-alpine` with password): `RedisUserStore`, AC-12, AC-15, AC-18. E2E: manual UAT on minikube (spec section 7); nginx routing is not automated.
- Seams: `UserStore` port with `InMemoryUserStore` fake (a `ConcurrentHashMap.putIfAbsent`; a `FailingUserStore` throws `StoreUnavailableException`); fixed `Clock` bean; `BCRYPT_COST=10` in tests; test key of 48 bytes in `application-test.properties`; builder `Users.alice()`; `OutputCaptureExtension`/Logback `ListAppender` for AC-8. Unit tests of `AdminSeeder` check outcomes, not Spring startup. Startup-failure tests (AC-13/14) use `ApplicationContextRunner`.
- Contract tests: MockMvc assertions on every status and exact `error` string in the api.md table, `Content-Type`, `Cache-Control: no-store`, no `passwordHash`/`password` key in any body. Login 401 bodies for unknown vs wrong password compared byte for byte. Token decoded with a second `NimbusJwtDecoder` built from the test key to prove header `alg=HS256` and claims. Negative tokens: none, malformed, other key, expired (clock advanced past skew), `alg=none`.
- Standards: tests named `ac6_wrong_password_returns_401` etc.; independent, no shared state, no real clock.

| AC | Level | Test focus |
| --- | --- | --- |
| AC-1, 3, 4, 5 | Web + unit | bodies, case-folding `ALICE`, each bad-password variant, missing body, no user created (fake store empty) |
| AC-2, 10, 11 | Web + unit | token claims and `exp`, `/auth/me` four bad-token cases |
| AC-6, 7 | Web | identical 401 bytes; hasher called once in both paths |
| AC-8 | Web | log capture across register, login ok/fail contains neither password nor hash nor token |
| AC-9 | Unit | two users same password, `$2` prefix, hashes differ |
| AC-12, 14 | Unit + integration | seed outcomes; second run no change; invalid admin password throws |
| AC-13, SEC-2 | Context runner | blank, 31-byte and placeholder (`changeme`, `aaaa...` x40) keys refuse start; placeholder message is distinct; no message contains the key |
| SEC-2, BR-6 | Web + unit | token missing `exp`, missing or blank `sub`, missing `roles`, role outside `CUSTOMER`/`ADMIN`: 401 on `/auth/me` |
| SEC-8 | Unit | `usernameHash` equals expected HMAC of lower-cased name, differs from plain SHA-256, same for `ALICE`/`alice`, changes with another key |
| NFR observability | Web | `/actuator/health/**` and `/actuator/metrics/**` return 200; other `/actuator/**` 401/403 |
| AC-15 | Integration | new context on same container still logs in |
| AC-16 | UAT | nginx route |
| AC-17 | CI | module in root pom; `mvnw.cmd -B -ntp -q test` runs all |
| AC-18 | Integration | 20 parallel registers of one name: one 201, rest 409 |
