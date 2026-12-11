# Architecture overview

<!-- Product-wide high-level design. The design-architect updates it when a work item changes the system;
people own it. Keep it current: it is what every new design starts from. -->

## System context
<!-- Users and external systems around this product. -->
```mermaid
flowchart LR
  U[Shopper / Admin browser] -->|HTTP NodePort 30080| F[frontend: nginx + Angular]
  F -->|/api/products| P[product-service]
  F -->|/api/cart| C[cart-service]
  F -->|/api/orders| O[order-service]
  F -->|/api/auth  proposed in REQ-001| A[auth-service]
  C --> R[(Redis)]
  A --> R
  C --> P
  O --> C
  O --> P
```

## Containers and components
| Container | Responsibility | State | Replicas |
| --- | --- | --- | --- |
| frontend (nginx) | Serves Angular; API gateway rewriting `/api/<svc>` to `/<svc>` (`frontend/nginx.conf`) | none | 2 |
| product-service | Catalogue and stock | in memory | 1 |
| cart-service | Carts, Redis hash `cart:<user>` | Redis | 2 |
| order-service | Checkout, calls cart and product | in memory | 1 |
| Redis | Cart store; user store `auth:user:<name>` with AOF + PVC + password (proposed in REQ-001) | volume (proposed in REQ-001) | 1 |
| auth-service (proposed in REQ-001) | Register, login, JWT issuing, `/auth/me` | Redis | 1 |

## Technology stack
| Layer | Technology | Version | Notes |
| --- | --- | --- | --- |
| Backend | Java, Spring Boot | 21, 3.3.5 | One Maven module per service; root aggregator `pom.xml` |
| Security | Spring Security, BCrypt, Nimbus JOSE (HS256) | Boot BOM | proposed in REQ-001 (ADR-0001) |
| Frontend | Angular served by nginx | see `frontend/package.json` | |
| Data | Redis | 7-alpine | |
| Runtime | Kubernetes (minikube), namespace `shopkube` | | `k8s/shopkube.yaml` |
| CI | GitHub Actions | | `.github/workflows/ci-cd.yml`; images to GHCR |

## Deployment
- Local: `deploy.ps1` builds images inside minikube and applies `k8s/shopkube.yaml`.
- CI: backend build, frontend build, minikube e2e checkout, GHCR publish on `main`.

## Cross-cutting concepts
- Authentication and authorization: none today; auth-service issues HS256 JWTs (`sub`, `roles`, 1 h) from Secret `auth-secrets` (proposed in REQ-001, ADR-0001); enforcement in other services is REQ-002.
- Error handling: JSON `{"error": "<message>"}` (cart-service; adopted by auth-service).
- Logging and observability: stdout logs; actuator liveness/readiness probes.
- Configuration and secrets: `application.properties` with `${ENV:default}`; secrets only from Kubernetes Secrets (proposed in REQ-001).
- Testing: JUnit / Spring Boot Test; no tests in existing modules yet.

## Architecture decisions
<!-- Index of docs/adr/: number, title, status. -->
| ADR | Title | Status |
| --- | --- | --- |
| 0001 | Issue HS256 JWTs from auth-service with a Secret-held shared key and Spring Security Nimbus | proposed |
| 0002 | Store auth users in the shared Redis with AOF persistence, a PVC and password auth | proposed |
