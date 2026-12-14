Verdict: PARTIAL

<!-- Format: short. Keep this document under 400 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

# Security testing: REQ-001 KAN-10: Create auth-service with register, login and JWT issuing

No live instance attacked. Evidence: Maven harness (243 passed, 0 failed, 5 skipped) and config review.

## Security controls (from docs/design/REQ-001/security.md)
| Control | Test | Expected | Result |
| --- | --- | --- | --- |
| SEC-1 | `nginx.conf` | 429 | Static only |
| SEC-2 | `JwtConfigTest`, `MeContractTest` | bad token/key refused | Pass |
| SEC-3 | `UserServiceTest` | 409 | Pass |
| SEC-4 | `RegisterContractTest` | CUSTOMER | Pass |
| SEC-5 | `LoginContractTest` | identical 401 | Pass; timing unmeasured |
| SEC-6 | `NoSecretsExposedTest`, log grep | no secrets | Pass |
| SEC-7 | `k8s/shopkube.yaml` | no argv password, NetworkPolicy | Static only |
| SEC-8 | `AuthAuditTest`, `RequestIdFilterTest` | HMAC, bad id replaced | Pass |
| SEC-9 | `BodySizeLimitFilterTest`, manifest | 413, `maxmemory` | Pass; Redis static |
| SEC-10 | `UserTest`, `LoginContractTest` | 72-byte limit | Pass |
| SEC-11 | pom, Dockerfile | no high CVEs, non-root | No CVE scan; accepted gap (spec Decisions) |

## Attacks tried
Harness cases only.

| Category | Method | Response | Result |
| --- | --- | --- | --- |
| Authentication | `alg=none`, other key, expired | 401 | Pass |
| Authorization | identity in query, other actuator paths | ignored, denied | Pass |
| Mass assignment | `roles` in body | CUSTOMER | Pass |
| Error leakage | malformed JSON, long values | not echoed | Pass |
| Injection, SSRF | charset rejection; no URL fetching | 400 | Pass; SSRF n/a |

## Scanner results
- `checks.md`: frontend audit, secret scan (1 file) passed; no backend audit or SAST.
- Secret grep: test fixtures and runbook generators only.

## Not tested
- Live HTTP (headers, CORS, smuggling, fuzzing, load, direct-pod): `sdlc env up` deploys to shared minikube, and permissions refused my local start (`cd ... && JWT_SECRET=... ADMIN_USERNAME=... ADMIN_PASSWORD=... ./mvnw.cmd -B -ntp -f auth-service/pom.xml spring-boot:run ...`).
- Real Redis (stored hash, AC-18, AUTH): no Docker daemon.
- nginx, NetworkPolicy, image: no isolated cluster or build.

## Environment
- `env up` ran `deploy.ps1`; it stopped at the Secret check. No cluster change.
- `env down` failed on Windows (`os.killpg`); `ng serve` on 8202 may still run.

## Defects
- None recorded (not proof of none).
