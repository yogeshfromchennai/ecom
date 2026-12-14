Verdict: PARTIAL

<!-- Format: short. Keep this document under 400 words. -->

# Functional, integration and regression testing: REQ-001

No product defect found. Real Redis, nginx, Docker image and cluster untested.

## Environment
- `sdlc/REQ-001`; no Docker or local Redis.
- Added `auth-service/src/test/java/com/shopkube/auth/QaBlackBoxTest.java`: whole app, real HTTP and Redis adapter, fake Redis server. 11/11 pass.
- `sdlc env up` ran `deploy.ps1`, which stopped at its Secret check. No cluster changes.

## Functional
| ID | Checked | Result |
| --- | --- | --- |
| AC-1,3 | 201, `roles` ignored, case-folded 409 | PASS |
| AC-4,5 | BR-1/BR-2 boundaries, messages | PASS |
| AC-2,10 | signature, claims, expiry, me | PASS |
| AC-6,7 | identical 401s | PASS |
| AC-8,9 | nothing leaked; distinct BCrypt hashes | PASS |
| AC-11 | bad, forged, expired tokens | PASS |
| AC-13,14 | startup refusal and warnings | PASS |
| AC-12,15 | app restart keeps users, one ADMIN | PARTIAL: fake Redis |
| AC-18 | 20 parallel: one 201 | PARTIAL: fake Redis |
| AC-16 | config read only | NOT TESTED: no nginx |
| AC-17 | tests run | PARTIAL: image not built |

## Error states
| Condition | Actual | Result |
| --- | --- | --- |
| Body, type, size, method, path | 400, 415, 413, 405, 404 | PASS |
| Redis stalled | 503, about 2 s | PASS |
| Redis down | 503; me and readiness OK; recovers | PASS |
| nginx 429, 413, 502 | | NOT TESTED |

## Integration
| Interaction | Result |
| --- | --- |
| Store, read back, create-if-absent | PASS (fake) |
| Real Redis durability and password | NOT TESTED |

Note: Redis down at boot skips the admin seed until restart (designed; AC-12).

## Regression
| Covers | How | Result |
| --- | --- | --- |
| All modules | `mvnw.cmd -B -ntp -q test`: 263 tests, 258 pass, 5 skipped (Redis) | PASS |
| Frontend (T20) | typecheck, build, audit | PASS |
| Cart through nginx | | NOT TESTED |
| Linked items | n/a: none | |

## Defects
- None.

## Blocking
- Needs Docker or disposable Redis, and nginx.
- `sdlc env down qa-functional-tester` fails on Windows (`os.killpg`); `ng serve` still on port 8201.
