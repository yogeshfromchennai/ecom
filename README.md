# ShopKube: sample microservice e-commerce on minikube

```
Browser ──> frontend (Angular + nginx gateway, NodePort 30080)
              ├─ /api/products ─> product-service (Spring Boot) ─ catalog + stock
              ├─ /api/cart     ─> cart-service    (Spring Boot) ─> Redis, calls product-service
              ├─ /api/orders   ─> order-service   (Spring Boot) ─> calls cart-service + product-service
              └─ /api/auth     ─> auth-service    (Spring Boot) ─> Redis: register, login, JWT
```

| Module | Stack | Port |
|---|---|---|
| product-service | Spring Boot 3.3, Java 21, Maven | 8080 |
| cart-service | Spring Boot 3.3 + Spring Data Redis | 8080 |
| order-service | Spring Boot 3.3, RestClient | 8080 |
| auth-service | Spring Boot 3.3.13, Spring Security, BCrypt, JWT (HS256) | 8080 |
| frontend | Angular 22 (standalone, signals), nginx | 80 |
| redis | redis:7-alpine, AOF on a PVC, password | 6379 |

API reference: `docs/api/openapi.yaml`. Architecture: `docs/architecture/overview.md`.

## Configure
Prerequisites: Docker Desktop (running), minikube, kubectl.

Create two Secrets once per cluster, before the first deploy. Values never go in git. Steps: `docs/runbooks/auth-service.md` ("Create the Secrets").

| Secret | Keys |
|---|---|
| `redis-auth` | `REDIS_PASSWORD` (required) |
| `auth-secrets` | `JWT_SECRET` (required); `ADMIN_USERNAME` and `ADMIN_PASSWORD` (optional, set both or neither) |

Settings. Every one has a default; "Secret" means never commit or print the value.

| Variable | Used by | Default | Secret | Set in |
|---|---|---|---|---|
| `JWT_SECRET` | auth-service | none: startup fails | yes | Secret `auth-secrets` |
| `ADMIN_USERNAME`, `ADMIN_PASSWORD` | auth-service | unset: no admin, one warning | yes | Secret `auth-secrets` |
| `REDIS_PASSWORD` | auth-service, cart-service, redis | empty: no password (local only) | yes | Secret `redis-auth` |
| `REDIS_HOST` | auth-service | `localhost` (`redis` in Kubernetes) | no | Deployment env |
| `REDIS_TIMEOUT_MS` | auth-service | `2000` | no | Deployment env |
| `JWT_TTL_SECONDS` | auth-service | `3600` | no | Deployment env |
| `BCRYPT_COST` | auth-service | `10` (allowed 10-12) | no | Deployment env |

Full list with comments: `auth-service/.env.example`. The frontend has no runtime settings; its gateway routes are in `frontend/nginx.conf`.

## Deploy to minikube
```powershell
.\deploy.ps1
```

It checks that both Secrets exist (it never reads their values), starts minikube, builds the five images inside minikube's Docker daemon (Maven and npm run inside multi-stage Docker builds, so no local JDK/Node is needed), applies `k8s/shopkube.yaml` and opens the shop.

The first deploy after REQ-001 resets carts once, because Redis now has a volume. Users are kept.

Useful commands:
```powershell
kubectl -n shopkube get pods
kubectl -n shopkube logs deploy/order-service
kubectl -n shopkube logs deploy/auth-service
kubectl -n shopkube scale deploy/cart-service --replicas=3
minikube service frontend -n shopkube --url
kubectl delete namespace shopkube   # remove everything, including Redis data
```

Operations (secrets, rollout, recovery, rollback): `docs/runbooks/auth-service.md`.

## Test
From the repo root (Docker is needed for the Redis integration test in auth-service):
```powershell
.\mvnw.cmd -B -ntp -q test
```
Frontend, in `frontend/`:
```powershell
npm install --no-audit --no-fund
npx tsc --noEmit -p tsconfig.app.json
npx ng build --configuration production
```
Manual checks, minikube only: `auth-service/uat/uat.ps1` (auth UAT), `auth-service/loadtest/load-test.ps1` (load), `k8s/check-manifest.ps1` (manifest rules, no cluster needed).

## CI/CD (GitHub Actions)
`.github/workflows/ci-cd.yml` runs on every push and pull request to `main`:

1. **Backend**: checkout, JDK 21, `mvn -B verify` for all four services.
2. **Frontend**: checkout, Node 22, Angular production build.
3. **Deploy to minikube + e2e**: starts minikube on the runner, builds the images, creates throwaway Secrets, applies `k8s/shopkube.yaml`. Then checks the shop (browse, add to cart, checkout) and the auth flow (register, login, `/me`, wrong password and missing token give 401), all through the gateway.
4. **Publish** (push to `main` only): pushes all five images to `ghcr.io/<owner>/shopkube-<service>`, tagged with the commit SHA and `latest`.

## Run locally without Kubernetes
`mvn package` in this folder builds all four services (root `pom.xml` is an aggregator).

- Product on 8081, cart on 8082 (needs Redis on localhost:6379), order on 8083 (`--server.port=808x`).
- Auth on 8084 (`--server.port=8084`): needs Redis and `JWT_SECRET`. Steps in `auth-service/README.md`.
- Then `npm install` and `npm start` in `frontend/`.

Note: `npm start` proxies only `/api/products`, `/api/cart` and `/api/orders` (`frontend/proxy.conf.json`). `/api/auth` is not proxied yet, so call auth on port 8084 directly, or use the minikube gateway.

Products and orders are held in memory (reset on restart). Carts and users persist in Redis.
