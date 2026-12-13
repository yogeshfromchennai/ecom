# Security design and threat model: REQ-001 KAN-10: Create auth-service with register, login and JWT issuing

<!-- Format: short. Keep this document under 700 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

<!-- Filled by the design-security-reviewer, after the other workstreams. -->

## Data flow
```mermaid
flowchart LR
  subgraph Untrusted
    C[Client / attacker]
  end
  subgraph Cluster[shopkube namespace, plain HTTP]
    N[nginx gateway]
    A[auth-service]
    R[(Redis + AOF PVC)]
    CS[cart-service]
    P[other pods]
  end
  S[[Secrets: auth-secrets, redis-auth]]
  C -- "TB1: register, login, me" --> N
  N -- "TB2: /auth/*" --> A
  A -- "TB3: auth:user:* + password" --> R
  CS --> R
  P -. "direct pod access, bypasses nginx" .-> A
  P -. "TB3 if no password" .-> R
  S -.-> A
  S -.-> R
```

## Threat model (STRIDE)
| Threat | Where | Sev | Mitigation required |
| --- | --- | --- | --- |
| S: credential stuffing, guessing (no rate limit, R3) | login | H | SEC-1 |
| S/E: forged token (weak key, `alg=none`, key low entropy) | `/auth/me`, REQ-002 | H | SEC-2 |
| E: seed name squatted: attacker registers `ADMIN_USERNAME` first, seed skips, "admin" is a CUSTOMER (or later a hostile owner) | register, seeder | M | SEC-3 |
| E: `roles` in register body (mass assignment) | register | M | SEC-4 |
| I: username enumeration by timing or non-ASCII/format paths | login | M | SEC-5 |
| I: hash, token, password in logs or errors (Jackson, Spring defaults, debug logs) | all | H | SEC-6 |
| I: Redis open, so any pod reads hashes or writes ADMIN users | TB3 | H | ADR-0002 `requirepass`; SEC-7 |
| I: Redis password in `redis-server` argv (visible via `ps`) | redis pod | L | SEC-7 |
| T/R: log injection via `X-Request-Id`; username hash dictionary-reversible | audit log | L | SEC-8 |
| D: BCrypt CPU flood on 100m pod; mass registration fills 128 Mi Redis (noeviction also breaks carts) | register, login | H | SEC-1, SEC-9 |
| D: oversize body when pod called directly (nginx cap bypassed) | all POST | M | SEC-9 |
| D/E: password over 72 bytes (multi-byte chars) makes BCrypt throw (500) or truncate | register | M | SEC-10 |
| T: JWT replay for 1 h, no revocation | token | L | Accepted (spec Q6) |
| S: key shared with verifiers (ADR-0001) | REQ-002 | M | Accepted; RS256 follow-up |
| I: plain HTTP carries passwords and tokens in-cluster | TB1, TB2 | M | Accepted on minikube; TLS at ingress before any non-local use |
| I: AOF/PVC holds hashes unencrypted | Redis | L | Accepted locally |
| Vulnerable components (A06) | pom.xml | M | SEC-11 |

OWASP Top 10 and API Top 10 covered: A01/API1/API5 (no IDOR, role only server-side), A02, A04, A05/API8 (errors, actuator), A07/API2, A09 (audit), A06 (SEC-11), API4 (limits), API6 (enumeration).

## Security design
- Authentication and authorization: register and login public; `/auth/me` is the only authenticated route, in the Spring Security chain (`auth-service` `SecurityConfig`). Identity comes only from the token `sub`; no id parameter. The chain permits `/actuator/health/**` and `/actuator/metrics/**` (cluster-internal; nginx never routes `/actuator`); all other `/actuator/**` and every other path is denied. Stateless, CSRF off, no CORS.
- Input validation and output encoding: strict BR-1/BR-2 before Redis or BCrypt; dedicated request record (no entity binding); JSON-only; fixed error strings that never echo input (api.md). Redis key charset excludes delimiters; no SQL or HTML built.
- Secrets and keys: `JWT_SECRET`, `ADMIN_*`, `REDIS_PASSWORD` only via Secrets and env; never in git, image, args or logs. Rotation invalidates all tokens (accepted).
- Sensitive data: BCrypt cost 10-12; hash only in `UserStore`/`UserService`; responses `Cache-Control: no-store`; token not logged. Verifiers pin HS256 (`NimbusJwtDecoder.withSecretKey`, `macAlgorithm(HS256)`).
- Audit logging: events and fields per operations.md and spec section 6; stdout JSON; retention is the cluster log default (no tamper resistance; accepted locally).
- Dependencies: Spring Boot BOM starters (security, oauth2-resource-server, validation, data-redis), Testcontainers (test). Boot 3.3.5 is old; audit not run here (no backend audit command), see SEC-11.
- Compliance: `docs/product/compliance.md` lists no obligations; its data inventory and audit rows match this design. GDPR erasure is open (Q8), operator deletes keys manually.

## Verdict
**OK with mitigations.** No blocking flaw; the design is sound if these are built:
- SEC-1: Add nginx `limit_req` (for example 5 r/s per client IP per nginx replica, burst 10) on `/api/auth/login` and `/register`, returning 429 `Too many requests` (in api.md errors; gateway-level, built in T11). If the owner declines, record R3 as an explicit risk acceptance at the gate.
- SEC-2: Startup check requires `JWT_SECRET` of at least 32 bytes and rejects obvious placeholders (blank, `changeme`, repeated single character); never log it. Decoder and encoder both pinned to HS256; require `exp`, non-blank `sub`, and `roles` limited to `CUSTOMER`/`ADMIN`. Tests for `alg=none`, wrong key, expired.
- SEC-3: Registration rejects the configured `ADMIN_USERNAME` with the normal 409. Seeder, when the key exists without role `ADMIN`, logs a WARN `admin_seed` outcome `conflict` (not "skipped").
- SEC-4: Register builds the user from `username` and `password` only; test that `roles:["ADMIN"]` yields `CUSTOMER`.
- SEC-5: The dummy hash uses the same `BCRYPT_COST` as real hashes; login with any malformed or oversize username takes the same dummy-compare path and returns the identical 401.
- SEC-6: Set `server.error.include-*=never`, disable Whitelabel and stack traces, map Jackson and Spring exceptions to the fixed bodies, keep `org.springframework.security` and Redis loggers at INFO or higher, no request logging filter. AC-8 log-capture test covers register, login success and failure.
- SEC-7: Redis password via a config file on an in-memory volume loaded with `--include`, not argv (operations.md OPS-2). Add a NetworkPolicy limiting Redis ingress to auth and cart pods, noting minikube's default CNI may not enforce it. Verify cart-service works with the password.
- SEC-8: Audit `usernameHash` is HMAC-SHA256 (not plain SHA-256) of the lower-cased username, keyed by a value derived from `JWT_SECRET` (lld.md), truncated; rotating `JWT_SECRET` changes it; `X-Request-Id` accepted only if `^[A-Za-z0-9-]{1,64}$`, else regenerated.
- SEC-9: Enforce the 1 KB body cap in the service (filter on Content-Length and streamed bytes), not only in nginx; set Redis `maxmemory` below the container limit.
- SEC-10: Validate the password's UTF-8 byte length is at most 72 (same 400 message) before BCrypt; test with multi-byte input.
- SEC-11: Before merge, check dependencies for high or critical CVEs (for example OWASP dependency-check or `mvn versions:display-dependency-updates`), bump Boot to the latest 3.3.x patch or newer if needed (frontend gate: `npm audit --audit-level=high --omit=dev` in `frontend/`). Run the container as non-root, with no secrets in the image.
