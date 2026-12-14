Verdict: PARTIAL

<!-- Format: short. Keep this document under 400 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

# Exploratory and compatibility testing: REQ-001 KAN-10: Create auth-service with register, login and JWT issuing

No product defect confirmed; most charters did not run. Local `spring-boot:run` on 8103, no Redis or Docker.

## Charters
| Charter | What was tried | Found |
| --- | --- | --- |
| C1 Registration with Redis down, to find wrong errors or leaks | About 19 repeated valid registers (curl retry); log search for password, admin name, key, hash | Every visible response 503 `Service unavailable`; no match in log; boot logged `admin_seed` `failed` and continued |
| C2 Username/password with unicode, NUL, spaces, boundaries (BR-1, BR-2) | Not tested: probe command refused | Suspicion below |
| C3 Content types, charsets, `Accept`, odd JSON (api.md) | Not tested: probe command refused | n/a: not run |
| C4 Authorization header variants, paths, methods (AC-11) | Not tested: probe command refused | n/a: not run |
| C5 Concurrency, restart, persistence, duplicates (AC-3, 12, 15, 18) | `mvnw.cmd -f auth-service/pom.xml test` | 248 tests, 0 failures, 5 skipped (all `RedisIntegrationTest`: no Docker). Not verified |
| C6 Token expiry, clock skew, valid-token use (AC-2, 10) | Not tested live: no login without Redis | Scripted tests only (C5 run) |

Unconfirmed suspicion: `lld.md` lower-cases before the BR-1 check, so Kelvin sign U+212A may pass as `k`. Check: register `{"username":"Kate","password":"Passw0rdX"}`, expect 400.

## Compatibility
| Target | Check | Result |
| --- | --- | --- |
| curl, HTTP/1.1, `application/json` | Register | 503 JSON as specified |
| Java standard client, HTTP/1.0, charsets, chunked | n/a: not run | Not tested |
| nginx `/api/auth` (AC-16) | No cluster or nginx | Not tested |
| Old clients, API versions | n/a: first, unversioned API | n/a |

## Blocking and environment
- Refused: three compound `cd && ... && curl --next` calls (C2-C4), not retried. Rerun needs them permitted, plus Redis.
- `sdlc env up` ran `deploy.ps1`; its log shows a stop at the Secret check (`redis-auth` missing), before build, apply or restart. No Secret or workload changed.
- `sdlc env down qa-exploratory-tester` fails on Windows (`os.killpg`). Left: env record, temp data folder, `ng serve` on 8203 (pids 24384, 3036).
- The 8103 instance (pid 24424) cannot be stopped from this shell; its 15-minute background limit ends it.

## Defects
- none recorded
