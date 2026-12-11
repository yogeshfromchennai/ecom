# Test plan: REQ-001 KAN-10: Create auth-service with register, login and JWT issuing

<!-- Format: short. Keep this document under 600 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

## Scope and approach
- In scope: new `auth-service` module (register, login, me, JWT, seed, Redis store, filters), its build in the root aggregator, cart-service Redis password change (OPS-4), nginx `/api/auth` route.
- Out of scope: token enforcement elsewhere, frontend, rate-limit behaviour beyond SEC-1 config, BR-4 timing (equal responses asserted, not timing).
- Levels per lld.md Test design: unit (JUnit 5, no Spring), web (`@WebMvcTest` + MockMvc, fake `UserStore`, fixed `Clock`), integration (`@SpringBootTest` + Testcontainers `redis:7-alpine` with password), UAT on minikube. Tests named `acN_...`; `BCRYPT_COST=10`, 48-byte test key.

## Coverage
| Covers | Test level | What is checked | Automated? |
| --- | --- | --- | --- |
| AC-1, AC-3, AC-4, AC-5 | web + unit | exact status/body, `ALICE` folds to `alice`, each weak-password and bad-username variant, missing body, no user stored on 400, no hash field | yes |
| AC-2, AC-10 | web + unit | claims `sub`, `roles`, `exp` = 1 h, `expiresAt` equals `exp`, `alg=HS256` via second decoder; me returns user | yes |
| AC-6, AC-7 | web | 401 bodies byte-identical; one BCrypt verify on both paths | yes |
| AC-8 | web | log capture over register, login ok/fail: no password, hash, token | yes |
| AC-9 | unit | `$2` prefix, differs from plaintext, two hashes differ | yes |
| AC-11 | web | none, malformed, other key, expired (clock past 60 s skew), `alg=none` all 401 `Unauthorized` | yes |
| AC-12 | unit + integration | CREATED, restart gives SKIPPED, no overwrite, login returns ADMIN | yes |
| AC-13, AC-14 | context runner | blank, 31-byte and placeholder key refuse start without printing key; missing admin warns once; weak admin password fails | yes |
| AC-15 | integration | new context on same Redis still logs in | yes |
| AC-16 | UAT | nginx rewrite reaches `/auth/*` | no: UAT script (TEST-2) |
| AC-17 | CI | module in root pom; `mvnw.cmd -B -ntp -q test` runs its tests; Docker image builds | yes (CI) |
| AC-18 | integration | 20 parallel registers of one name: one 201, rest 409 | yes |
| NFR errors/limits | web | 413 over 1 KB, 415 non-JSON, 400 wrong field types, 503 with failing store, `/auth/me` works then, readiness up | yes |
| NFR observability | web | `/actuator/health/**` and `/actuator/metrics/**` respond, all other `/actuator/**` denied, audit event and counters emitted | yes |

## Regression
- No existing Java tests (no `src/test` files found), so no linked ACs. Characterization test: cart-service Redis config still starts with empty and set `REDIS_PASSWORD` (OPS-4).
- Run `mvnw.cmd -B -ntp -q test` for the whole aggregator (cart, other services, auth-service); frontend untouched, no frontend run.
- Manual after deploy: cart add/read through nginx still works with the Redis password; `/api/cart` and other nginx locations unchanged.

## Performance and load
| NFR | Scenario | Target | How measured |
| --- | --- | --- | --- |
| Latency register/login | 10 req/s for 2 min, 1,000 distinct users, cost 10, minikube | p95 under 500 ms | TEST-1 script, client-side percentiles |
| Latency me | 50 req/s, 1 min, valid token | p95 under 100 ms | TEST-1 |
| Capacity | seed 10,000 users, then login a sample | all succeed; Redis memory under 80% of 128 Mi | TEST-1, `redis-cli info memory` |

TEST-1: load script (PowerShell or k6) in `auth-service/loadtest/`. Run by an agent against minikube, not in CI.

## Security tests
| Mitigation | Test |
| --- | --- |
| SEC-1 | nginx config check: `limit_req` on login and register; manual burst returns 429 (UAT) |
| SEC-2 | `alg=none`, wrong key, expired, missing `sub`/`roles`, role outside enum rejected; placeholder key (`changeme`, repeated char) refuses start |
| SEC-3 | register `ADMIN_USERNAME` gets 409; seeder logs `conflict` when existing user lacks ADMIN |
| SEC-4 | register with `roles:["ADMIN"]` yields CUSTOMER |
| SEC-5 | malformed, non-ASCII and oversize usernames give identical 401 via dummy compare |
| SEC-6 | log capture (AC-8); error bodies never echo input (malformed JSON, long values); no stack trace or message in 500 |
| SEC-7 | cart and auth integration against password-protected Redis; manifest check for NetworkPolicy and no password in argv |
| SEC-8 | audit hash differs from plain SHA-256 and is stable; bad `X-Request-Id` regenerated |
| SEC-9 | 413 on Content-Length and streamed over 1024 bytes; Redis `maxmemory` set in manifest |
| SEC-10 | 73-byte multi-byte password gives 400 with the AC-4 message |
| SEC-11 | dependency CVE check (OWASP dependency-check) before merge; Dockerfile non-root; secret scan passes |
- Also: fuzz username and password with control chars, `:`, `*`, newlines (Redis key injection); `/auth/me` reads no id from input.

## UAT
| Scenario | Steps | Expected |
| --- | --- | --- |
| 1 | Register, login via `/api/auth`, decode token, call `/api/auth/me` | 201, 200 with `sub=alice`, CUSTOMER; me matches (agent, TEST-2) |
| 2 | Login with wrong password and unknown user | identical 401 bodies (agent, TEST-2) |
| 3 | Login as admin, delete pod, retry alice and admin | both log in after restart (agent, TEST-2) |
| 4 | Deploy without `auth-secrets` | pod `CreateContainerConfigError`; with a short key, startup refused, key not in logs (person, needs cluster edits) |

TEST-2: PowerShell UAT script `auth-service/uat/uat.ps1` for scenarios 1-3, plus 429 and 413 checks.

## Test data and environments
- Data: throwaway usernames per run, test-only key and admin password, no real secrets committed.
- Environments: unit/web in-JVM; integration needs Docker for Testcontainers (confirm CI runner has it, else tag `@Tag("redis")` and run as UAT); minikube `shopkube` for UAT and load.

## Entry and exit criteria
- Start testing when: design approved, tasks planned, `auth-service` module compiles.
- Done when: all must ACs pass in automated tests; regression suite green; NFR targets met; no open high-severity findings
