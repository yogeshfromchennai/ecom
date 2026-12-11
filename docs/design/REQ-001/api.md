# API and integration design: REQ-001 KAN-10: Create auth-service with register, login and JWT issuing

<!-- Filled by the design-data-api-designer. If the framework generates OpenAPI from code, the contract below is
the target the generated schema must match; otherwise also update docs/api/openapi.yaml. -->

Conventions copied from `cart-service/src/main/java/com/shopkube/cart/CartController.java`: camelCase JSON, flat error body `{"error": "<message>"}` (spec Q7). This differs from the nested error shape in `docs/standards/api.md`; the spec fixes exact messages (AC-3 to AC-6, AC-11), so the project convention wins and there are no error codes. Status codes follow the standard. Service paths are `/auth/...`; nginx exposes them as `/api/auth/...` (strip `/api`, AC-16). No `docs/api/openapi.yaml` exists in the repo, so none is updated (the fragment below is the contract; auth-service does not generate OpenAPI).

## Endpoints
| Method | Path (service / via nginx) | Purpose | Auth | AC |
| --- | --- | --- | --- | --- |
| POST | `/auth/register` / `/api/auth/register` | Create a CUSTOMER account | none | AC-1, 3, 4, 5, 8, 9, 18 |
| POST | `/auth/login` / `/api/auth/login` | Verify credentials, issue JWT | none | AC-2, 6, 7, 8 |
| GET | `/auth/me` / `/api/auth/me` | Caller identity from token | Bearer JWT | AC-10, 11 |
| GET | `/actuator/health/liveness`, `/actuator/health/readiness` (service only, not routed by nginx) | Kubernetes probes | none | spec section 3 |

The path `/auth/register` is an action, not a resource collection, as the spec and Jira fix it; accepted deviation from the "plural nouns" rule.

## Contract
```yaml
openapi: 3.1.0
info:
  title: ShopKube auth-service
  version: 1.0.0
servers:
  - url: /api   # via nginx; the service itself serves /auth/...
paths:
  /auth/register:
    post:
      operationId: register
      summary: Create a CUSTOMER account
      security: []
      requestBody:
        required: true
        content:
          application/json:
            schema: { $ref: '#/components/schemas/Credentials' }
            example: { username: alice, password: Passw0rdX }
      responses:
        '201':
          description: Created
          content:
            application/json:
              schema: { $ref: '#/components/schemas/UserView' }
              example: { username: alice, roles: [CUSTOMER] }
        '400':
          description: Invalid username, password or body
          content:
            application/json:
              schema: { $ref: '#/components/schemas/Error' }
              examples:
                username: { value: { error: 'Username must be 3-32 characters: letters, digits, . _ -' } }
                password: { value: { error: 'Password must be 8-72 characters and contain a letter and a digit' } }
        '409':
          description: Username taken (case-insensitive)
          content:
            application/json:
              schema: { $ref: '#/components/schemas/Error' }
              example: { error: Username already taken }
        '413': { $ref: '#/components/responses/TooLarge' }
        '415': { $ref: '#/components/responses/UnsupportedMedia' }
        '429': { $ref: '#/components/responses/TooManyRequests' }
        '503': { $ref: '#/components/responses/Unavailable' }
        '500': { $ref: '#/components/responses/ServerError' }
  /auth/login:
    post:
      operationId: login
      summary: Exchange credentials for a JWT
      security: []
      requestBody:
        required: true
        content:
          application/json:
            schema: { $ref: '#/components/schemas/Credentials' }
            example: { username: alice, password: Passw0rdX }
      responses:
        '200':
          description: Authenticated
          content:
            application/json:
              schema: { $ref: '#/components/schemas/LoginResponse' }
              example:
                token: eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJhbGljZSJ9.signature
                expiresAt: '2026-12-11T11:00:00Z'
                roles: [CUSTOMER]
        '400':
          description: Missing body, username or password (not a credential check)
          content:
            application/json:
              schema: { $ref: '#/components/schemas/Error' }
              example: { error: Invalid request }
        '401':
          description: Unknown username or wrong password (identical, BR-4)
          content:
            application/json:
              schema: { $ref: '#/components/schemas/Error' }
              example: { error: Invalid username or password }
        '413': { $ref: '#/components/responses/TooLarge' }
        '415': { $ref: '#/components/responses/UnsupportedMedia' }
        '429': { $ref: '#/components/responses/TooManyRequests' }
        '503': { $ref: '#/components/responses/Unavailable' }
        '500': { $ref: '#/components/responses/ServerError' }
  /auth/me:
    get:
      operationId: me
      summary: Current user from the bearer token (no Redis call)
      security: [ { bearerAuth: [] } ]
      responses:
        '200':
          description: Token valid
          content:
            application/json:
              schema: { $ref: '#/components/schemas/UserView' }
              example: { username: alice, roles: [CUSTOMER] }
        '401':
          description: Missing, malformed, wrongly signed or expired token (no cause given, AC-11)
          headers:
            WWW-Authenticate: { schema: { type: string, example: Bearer } }
          content:
            application/json:
              schema: { $ref: '#/components/schemas/Error' }
              example: { error: Unauthorized }
        '500': { $ref: '#/components/responses/ServerError' }
components:
  securitySchemes:
    bearerAuth: { type: http, scheme: bearer, bearerFormat: JWT }
  schemas:
    Credentials:
      type: object
      required: [username, password]
      additionalProperties: true   # unknown fields such as roles are ignored, never applied (BR-3)
      properties:
        username: { type: string, minLength: 3, maxLength: 32, pattern: '^[A-Za-z0-9._-]+$', description: 'Stored lower-cased (BR-1)' }
        password: { type: string, minLength: 8, maxLength: 72, writeOnly: true, description: 'Letter and digit required (BR-2); not trimmed' }
    UserView:
      type: object
      required: [username, roles]
      properties:
        username: { type: string, description: 'Lower-cased' }
        roles: { type: array, items: { type: string, enum: [CUSTOMER, ADMIN] }, minItems: 1 }
    LoginResponse:
      type: object
      required: [token, expiresAt, roles]
      properties:
        token: { type: string, description: 'HS256 JWT; claims sub, roles, iat, exp (ADR-0001)' }
        expiresAt: { type: string, format: date-time, description: 'UTC, equals token exp (BR-6)' }
        roles: { type: array, items: { type: string, enum: [CUSTOMER, ADMIN] } }
    Error:
      type: object
      required: [error]
      properties:
        error: { type: string, description: 'Human-readable; fixed text per case; never echoes input' }
  responses:
    TooLarge:
      description: Body over 1 KB
      content: { application/json: { schema: { $ref: '#/components/schemas/Error' }, example: { error: Request too large } } }
    TooManyRequests:
      description: Gateway rate limit (nginx, 5 r/s per client IP, burst 10) on login and register; not produced by the service
      content: { application/json: { schema: { $ref: '#/components/schemas/Error' }, example: { error: Too many requests } } }
    UnsupportedMedia:
      description: Content-Type is not application/json
      content: { application/json: { schema: { $ref: '#/components/schemas/Error' }, example: { error: Unsupported media type } } }
    Unavailable:
      description: Redis unreachable or timed out (2 s)
      content: { application/json: { schema: { $ref: '#/components/schemas/Error' }, example: { error: Service unavailable } } }
    ServerError:
      description: Unexpected failure; no detail
      content: { application/json: { schema: { $ref: '#/components/schemas/Error' }, example: { error: Internal server error } } }
```

### JWT (response artefact, ADR-0001)
| Part | Value |
| --- | --- |
| Header | `alg=HS256`, `typ=JWT` |
| Claims | `sub` (lower-case username), `roles` (array of `CUSTOMER`/`ADMIN`, no `ROLE_` prefix), `iat`, `exp` = `iat` + 3600 s |
| Not present | password, hash, email, any PII beyond username |
| Verifiers | accept only HS256, require `exp`, `sub`, `roles`; clock skew up to 60 s (spec section 3); `/auth/me` returns `sub` and `roles` from the token |

Adding claims later is backward compatible; renaming or removing `sub` or `roles` is breaking (REQ-002 depends on them).

## Errors
One shape: `{"error": "<message>"}`, `Content-Type: application/json`. Messages are fixed strings, never built from input. The `error` text is also the only identifier (no `code`), so exact strings are part of the contract.

| Status | Body `error` | When |
| --- | --- | --- |
| 201 | n/a | Registered (no `Location`: no per-user resource URL exists) |
| 400 | `Username must be 3-32 characters: letters, digits, . _ -` | Register: username missing, blank, wrong length or charset (AC-5). Checked before the password |
| 400 | `Password must be 8-72 characters and contain a letter and a digit` | Register: password missing-or-rule-breaking, including over 72 (AC-4) |
| 400 | `Invalid request` | Register or login: no body, malformed JSON, wrong field types; login with a missing username or password |
| 401 | `Invalid username or password` | Login: unknown username or wrong password, byte-identical (AC-6, AC-7). Login does not apply username format rules, so a malformed username is also 401 |
| 401 | `Unauthorized` | `/auth/me`: no header, malformed, bad signature, wrong algorithm, expired (AC-11); sends `WWW-Authenticate: Bearer` |
| 404 | `Not found` | Any other path |
| 405 | `Method not allowed` | Wrong method on a known path |
| 409 | `Username already taken` | Register: key exists (AC-3), incl. concurrent loser (AC-18) |
| 413 | `Request too large` | Body over 1 KB |
| 415 | `Unsupported media type` | Content-Type not `application/json` on POST |
| 429 | `Too many requests` | Login or register above 5 r/s per client IP (burst 10); returned by nginx, not the service (SEC-1) |
| 500 | `Internal server error` | Unhandled exception; no stack or class names |
| 503 | `Service unavailable` | Redis error or 2 s timeout on register or login |

Not used: 403 (no admin-only endpoint yet), 422 (400 per spec). The service itself never returns 429 (spec Q6: no in-service rate limiting).

## Behaviour
- Authentication and authorization:
  - `register` and `login`: public. `/auth/me` and nothing else requires `Authorization: Bearer <jwt>`. Stateless Spring Security chain, CSRF off (no cookies, no sessions), CORS not enabled (same-origin through nginx).
  - Roles are never read from request bodies (BR-3). `/auth/me` identity comes from the token only, no id parameter, so no IDOR.
  - Login runs BCrypt against a dummy hash when the user is unknown, so the status, body and timing match (BR-4).
  - Never logged or returned: password, hash, token, Authorization header, signing key (BR-5). Responses to login and register carry `Cache-Control: no-store`.
- Idempotency and retries:
  - `register` is not idempotent: repeat gives 409 and changes nothing. A client that lost a 201 response should log in. Clients must not auto-retry a 503 on register more than once or twice with backoff; the write is atomic so a retry is safe.
  - `login` is safe to retry (read plus a new token each time; earlier tokens remain valid until expiry). `/auth/me` is a safe GET.
  - No idempotency keys.
- Pagination, limits and rate limits: no list endpoints. Body cap 1 KB. Username max 32, password max 72 (checked before hashing). Rate limiting: gateway-level only (nginx `limit_req` on login and register, 5 r/s per client IP, burst 10, 429; SEC-1, mitigates R3). Spec Q6 rules out in-service limiting, so direct pod calls are limited only by BCrypt cost 10-12.
- Versioning and compatibility: no version in the path (consistent with other services, internal API behind nginx). New endpoints under `/auth/` are additive; adding optional response fields or token claims is non-breaking; changing messages, `sub`/`roles` or the algorithm is breaking and needs a new version or a coordinated change with verifiers (ADR-0001 follow-up: RS256). Clients must ignore unknown response fields.
- Request examples: `curl -X POST /api/auth/login -H 'Content-Type: application/json' -d '{"username":"alice","password":"Passw0rdX"}'`.

## Integrations
| System | Call | Timeout | Retries | On failure |
| --- | --- | --- | --- | --- |
| Redis (`redis:6379`, password from `REDIS_PASSWORD`) | Register: `SET auth:user:<u> <json> NX`; login: `GET auth:user:<u>`; seed: `SET ... NX` | Connect and command 2 s | None in-request (no retry storm, spec Q9); the client may retry. Lettuce reconnects automatically in the background | 503 `Service unavailable`; `/auth/me` unaffected; readiness probe may report down so nginx/Service stops routing (operations.md). Seed failure at startup: log one warning, continue, no admin (unless the password breaks BR-2, then fail startup, AC-14) |
| Secret `auth-secrets` (env `JWT_SECRET`, `ADMIN_USERNAME`, `ADMIN_PASSWORD`) | Read once at startup | n/a | n/a | Key unset or under 32 bytes: refuse to start with a message that omits the key (AC-13); admin vars missing: warn only (AC-14) |
| Secret `redis-auth` (env `REDIS_PASSWORD`) | Read at startup | n/a | n/a | Wrong or missing password: Redis auth error, so 503 on register and login; logged without the value |
| nginx `/api/auth` (inbound) | `location /api/auth/` proxy to `http://auth-service:8080/auth/`, `client_max_body_size 1k` | nginx default 60 s read | none | Client sees 502 or 504 from nginx |

Consumers (later): cart-service and order-service verify tokens locally with the same key (REQ-002); they never call auth-service per request, so there is no runtime dependency to time out.
