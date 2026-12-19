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
| product-service | Spring Boot 3.3.13, Java 21, Maven, Spring Security (JWT, service credential) | 8080 |
| cart-service | Spring Boot 3.3.13 + Spring Data Redis, Spring Security (JWT) | 8080 |
| order-service | Spring Boot 3.3.13, RestClient, Spring Security (JWT) | 8080 |
| auth-service | Spring Boot 3.3.13, Spring Security, BCrypt, JWT (HS256) | 8080 |
| frontend | Angular 22 (standalone, signals), nginx | 80 |
| redis | redis:7-alpine, AOF on a PVC, password | 6379 |

API reference: `docs/api/openapi.yaml`. Architecture: `docs/architecture/overview.md`.

## Configure
Prerequisites: Docker Desktop (running), minikube, kubectl.

Create three Secrets once per cluster, before the first deploy. Values never go in git. Steps: `docs/runbooks/auth-service.md` ("Create the Secrets") and `docs/runbooks/cart-order-jwt.md` (`service-credentials`).

| Secret | Keys |
|---|---|
| `redis-auth` | `REDIS_PASSWORD` (required) |
| `auth-secrets` | `JWT_SECRET` (required; auth, cart, order and product read it); `ADMIN_USERNAME` and `ADMIN_PASSWORD` (optional, set both or neither) |
| `service-credentials` | `RESERVE_SERVICE_TOKEN` (required; order and product only) |

Settings. Most have a default; "Secret" means never commit or print the value.

| Variable | Used by | Default | Secret | Set in |
|---|---|---|---|---|
| `JWT_SECRET` | auth, cart, order, product | none: startup fails | yes | Secret `auth-secrets` |
| `RESERVE_SERVICE_TOKEN` | order, product | none: startup fails; 32+ bytes, visible ASCII, not `JWT_SECRET` | yes | Secret `service-credentials` |
| `DOWNSTREAM_TIMEOUT` (property `downstream.timeout`) | order | `2s` (connect and read); no retry | no | Deployment env, optional |
| `CART_SERVICE_URL` | order | `http://localhost:8082` | no | Deployment env |
| `PRODUCT_SERVICE_URL` | order, cart | `http://localhost:8081` | no | Deployment env |
| `ADMIN_USERNAME`, `ADMIN_PASSWORD` | auth-service | unset: no admin, one warning | yes | Secret `auth-secrets` |
| `REDIS_PASSWORD` | auth-service, cart-service, redis | empty: no password (local only) | yes | Secret `redis-auth` |
| `REDIS_HOST` | auth-service, cart-service | `localhost` (`redis` in Kubernetes) | no | Deployment env |
| `REDIS_TIMEOUT_MS` | auth-service | `2000` | no | Deployment env |
| `JWT_TTL_SECONDS` | auth-service | `3600` | no | Deployment env |
| `BCRYPT_COST` | auth-service | `10` (allowed 10-12) | no | Deployment env |

Full list with comments: `.env.example` in each of the four services. The frontend has no runtime settings; its gateway routes are in `frontend/nginx.conf`.

Scripts (not services): `PROBE_BASE_URL` (default `http://localhost:30080`) and `PROBE_TOKEN` (a user JWT, Secret-like: set it in the environment only, never as an argument) for `k8s/probe.ps1`; `LOADTEST_AUTH_URL`, `LOADTEST_CART_URL`, `LOADTEST_ORDER_URL`, `LOADTEST_PRODUCT_URL` and `LOADTEST_PASSWORD` (Secret-like) for `order-service/loadtest/load-test.ps1` (`order-service/loadtest/README.md`).

## Deploy to minikube
```powershell
.\deploy.ps1
```

It checks that the three Secrets exist (it never reads their values), starts minikube, builds the five images inside minikube's Docker daemon (Maven and npm run inside multi-stage Docker builds, so no local JDK/Node is needed), applies `k8s/shopkube.yaml` and opens the shop.

The first deploy after REQ-001 resets carts once, because Redis now has a volume. Users are kept. After the REQ-002 deploy, delete the old `cart:*` keys once (irreversible; command in `docs/runbooks/cart-order-jwt.md`, "Rollout").

## Shop API routes (REQ-002)
Cart and order calls need `Authorization: Bearer <token>` from `POST /api/auth/login`. The user is the token's `sub`: no user name goes in the path. Without a valid token the answer is 401. Contract: `docs/api/openapi.yaml`.

| Route (through the gateway) | Token |
|---|---|
| `GET /api/products`, `GET /api/products/{id}` | none |
| `GET /api/cart/me`, `POST /api/cart/me/items`, `DELETE /api/cart/me/items/{productId}`, `DELETE /api/cart/me` | user |
| `POST /api/orders/me/checkout`, `GET /api/orders/me` | user |
| `POST /api/products/{id}/reserve` | order-service only (`X-Service-Token`); nginx strips that header, so a browser gets 401 and a user token 403 |

The old `/api/cart/{user}` and `/api/orders/{user}` routes are gone (404 with a token, 401 without one). The Angular app has login, register and logout (REQ-003); cart and checkout need a signed-in user.

Useful commands:
```powershell
kubectl -n shopkube get pods
kubectl -n shopkube logs deploy/order-service
kubectl -n shopkube logs deploy/auth-service
kubectl -n shopkube scale deploy/cart-service --replicas=3
minikube service frontend -n shopkube --url
kubectl delete namespace shopkube   # remove everything, including Redis data
```

Operations (secrets, rollout, recovery, rollback): `docs/runbooks/auth-service.md`; cart, order and product tokens: `docs/runbooks/cart-order-jwt.md`.

## Test
From the repo root (Docker is needed for the Redis integration test in auth-service):
```powershell
.\mvnw.cmd -B -ntp -q test
```
Frontend, in `frontend/`:
```powershell
npm install --no-audit --no-fund
npx tsc --noEmit -p tsconfig.app.json
npx ng test --watch=false
npx ng build --configuration production
```
Manual checks, minikube only: `auth-service/uat/uat.ps1` (auth UAT), `auth-service/loadtest/load-test.ps1` (load), `order-service/loadtest/load-test.ps1` (cart and checkout p95, see its README), `k8s/probe.ps1` (read-only smoke, `PROBE_TOKEN` optional), `k8s/check-manifest.ps1` (manifest rules, no cluster needed).

## CI/CD (GitHub Actions)
`.github/workflows/ci-cd.yml` runs on every push and pull request to `main`:

1. **Backend**: checkout, JDK 21, `mvn -B verify` for all four services.
2. **Frontend**: checkout, Node 22, Angular production build.
3. **Deploy to minikube + e2e**: starts minikube on the runner, builds the images, creates throwaway Secrets (the reserve credential is random and masked), runs `k8s/check-manifest.ps1`, applies `k8s/shopkube.yaml`. Then, all through the gateway: the public pages, the auth flow (register, login, `/me`, wrong password 401), shop calls with the token (add, checkout, empty cart), 401 without a token on cart and orders, 401 and 403 on reserve, old `/cart/{user}` and `/orders/{user}` routes 404, and a scan of the service logs for tokens, credentials and user names.
4. **Publish** (push to `main` only): pushes all five images to `ghcr.io/<owner>/shopkube-<service>`, tagged with the commit SHA and `latest`.

## Run locally without Kubernetes
`mvn package` in this folder builds all four services (root `pom.xml` is an aggregator).

Export the settings first (the apps do not read `.env` files; see each `.env.example` and `docs/runbooks/cart-order-jwt.md`, "Local run"). Use the same `JWT_SECRET` in all four services and the same `RESERVE_SERVICE_TOKEN` in order and product. Each service refuses to start without its required settings.

- Product on 8081, cart on 8082 (needs Redis on localhost:6379), order on 8083 (`--server.port=808x`). Needs `JWT_SECRET` (all three) and `RESERVE_SERVICE_TOKEN` (order, product).
- Auth on 8084 (`--server.port=8084`): needs Redis and `JWT_SECRET`. Steps in `auth-service/README.md`.
- Get a token from auth on 8084, then call cart on 8082 and order on 8083 with it (`/cart/me`, `/orders/me/checkout`).
- Then `npm install` and `npm start` in `frontend/`.

Note: `npm start` proxies `/api/products`, `/api/cart`, `/api/orders` and `/api/auth` (`frontend/proxy.conf.js`); `/api/auth` goes to auth-service on local port 8084, so start it there for register, login and logout in the UI. Without auth-service running, login and register show an error.

Products and orders are held in memory (reset on restart). Carts and users persist in Redis.
