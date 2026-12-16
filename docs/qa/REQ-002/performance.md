Verdict: PARTIAL

# Performance testing: REQ-002 KAN-11: Secure cart and order APIs with JWT and take user from token

<!-- Written by the qa-performance-tester, alone on the machine so the numbers are not disturbed. -->

## Setup
- Build and how it was started: sdlc/REQ-002 at 46003d9. In-process JUnit run of cart-service and order-service (Java 21, Spring Boot 3.3.13) with fake Redis and HTTP stubs for product-service and cart-service. Scratch driver in a temporary worktree, removed afterwards; nothing committed. `sdlc env up` not run.
- Data volume: 20 carts (cart run), 60 users (checkout run). 10,000 rows not seeded: no real Redis here.
- Tool: scratch open-loop driver (HTTP/1.1, latency from scheduled send time). TEST-1 `order-service/loadtest/load-test.ps1` not run: needs the four services and Redis on minikube, and PowerShell is not an allowed command here.
- Machine: Windows 11 Pro, local. Client, app, fake Redis and stubs share one JVM: indicative only, not production capacity.

## Results
| NFR target | Scenario | Load | p50 ms | p95 ms | p99 ms | Errors | Result |
| --- | --- | --- | --- | --- | --- | --- | --- |
| NFR-1 cart p95 < 300 ms | GET, add, remove mix, 20 users | 10 req/s, 30 s (n=300) | 10.8 | 23.6 | 28.8 | 0 non-200, 0 transport | Pass, indicative (fake Redis) |
| NFR-1 checkout p95 < 1 s | 1-unit checkouts, 20 users x 10 rounds | 10 req/s (n=200) | 17.1 | 25.6 | 27.6 | 0 non-201 | Pass, indicative (stubs) |
| NFR-1 cart, real stack | TEST-1 | 10 req/s, 5 min | n/a | n/a | n/a | n/a | NOT TESTED: minikube |
| NFR-1 checkout, real stack | TEST-1, 160 units | 10 req/s | n/a | n/a | n/a | n/a | NOT TESTED: minikube |
| Stability (cart mix) | soak | 10 req/s, 60 s (n=600) | 12.2 | 19.7 | 21.6 | 0 | Pass, indicative |

The 30 s cart run repeated in the soak at p95 19.7 ms against 23.6 ms. Checkout was run once.

## Resource usage
In-JVM figures for the whole test JVM. Process RSS, file handles and OS connection counts were not sampled (no allowed command).

| Load | CPU peak / steady | Memory peak / steady | Connections | Result |
| --- | --- | --- | --- | --- |
| Cart 10 req/s, 30 s | 4% / 3% | heap 79 / 75 MB | fake Redis sockets: 1 at end | measured in-JVM |
| Cart 60 req/s, 10 s | 10% / 8% | heap 89 / 59 MB | n/a | measured in-JVM |
| Checkout 10 req/s | 6% / 2% | heap 124 / 124 MB | n/a | measured in-JVM |
| Checkout 30 req/s | 13% / 4% | heap 179 / 87 MB | n/a | measured in-JVM |

## Scalability and stability
- Cold start: first 50 cart requests after boot p95 1,051 ms; first 40 checkouts p95 337 ms (JIT, lazy init, Redis connect). TEST-1 warm-up excludes this; confirm on minikube.
- Breaking point: none in-process up to 60 req/s cart (p95 19.3 ms) and 30 req/s checkout (p95 22.3 ms). 60 req/s checkout not tried.
- Soak: 60 s at 10 req/s, 600 requests, 0 errors; heap peak 91 MB, last 64 MB; threads peak 61; no growth seen. A multi-minute soak was not run.

## Defects
- None recorded. No NFR missed in-process; the cold-start tail is an observation, not a confirmed defect.

## Not tested
- TEST-1 on minikube (both NFRs), real Redis memory, 10,000-row seed, file handles and OS connection counts, restart (NFR-3), multi-minute soak.
