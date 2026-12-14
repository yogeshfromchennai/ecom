Verdict: N/A: no NFR was measured. This shell has no Redis, no HTTP or load client and no PowerShell; the only runnable target is the in-process fake Redis harness.

# Performance testing: REQ-001 KAN-10: Create auth-service with register, login and JWT issuing

<!-- Written by the qa-performance-tester, alone on the machine so the numbers are not disturbed. -->

## Setup
- Build and how it was started: not started. A local run needs a real Redis (`REDIS_HOST`), which is absent. Harness only: `./mvnw.cmd -B -ntp -q -f auth-service/pom.xml test -Dtest=QaBlackBoxTest`, 11 of 11 pass in 33.7 s. Fake Redis, not representative.
- Data volume: none seeded (no Redis). Harness: 20 parallel registers of one name gave one 201 and 19 409 (AC-18, fake Redis).
- Tool: none run. TEST-1 `auth-service/loadtest/load-test.ps1` needs PowerShell and minikube. curl, hey, k6 and ps are not allowed in this shell.
- Machine: Windows 11 Pro, local. Any figure would be local, not production capacity.
- `sdlc env up` and `deploy.ps1` were not run (shared cluster). Nothing was started, so nothing is left running.

## Results
| NFR target | Scenario | Load | p50 | p95 | p99 | Errors | Result |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Latency register/login p95 < 500 ms | TEST-1 mixed, 1,000 users, cost 10 | 10 req/s, 2 min | n/a | n/a | n/a | n/a | not tested: no Redis, no load tool |
| Latency `/auth/me` p95 < 100 ms | TEST-1 me | 50 req/s, 1 min | n/a | n/a | n/a | n/a | not tested: no running service |
| Capacity 10,000 users, Redis < 80% of 128 Mi | TEST-1 seed and sample logins | 10,000 users | n/a | n/a | n/a | n/a | not tested: no Redis |

## Resource usage
| Load | CPU peak / steady | Memory peak / steady | Connections | Result |
| --- | --- | --- | --- | --- |
| none run | n/a | n/a | n/a | not tested: no process started |

## Scalability and stability
- Breaking point: not measured.
- Risk for TEST-1 on minikube: BCrypt cost 10 costs about 60-100 ms per hash (operations.md). At 10 req/s of register and login, every request hashes, so about 0.6-1.0 CPU core is needed. The pod requests 100m and has no CPU limit, so the p95 target depends on the node. Watch `auth.bcrypt`.
- Soak (minutes): not run.
- Doc gap (not measured): the test plan targets Redis under 80% of 128 Mi; the manifest sets `maxmemory 64mb` (verification.md).

## Defects
- None recorded. No product defect was observed, and no NFR scenario ran.

## Not tested
- Latency, throughput, capacity, resource sampling and soak: no Redis or Docker here, and no allowed load or sampling command. Needs a TEST-1 run against minikube (with `-AllowNonLocalHost` or a port-forward) by an agent with cluster access.
