# ShopKube: sample microservice e-commerce on minikube

```
Browser ──> frontend (Angular + nginx gateway, NodePort 30080)
              ├─ /api/products ─> product-service (Spring Boot) ─ catalog + stock
              ├─ /api/cart     ─> cart-service    (Spring Boot) ─> Redis, calls product-service
              └─ /api/orders   ─> order-service   (Spring Boot) ─> calls cart-service + product-service
```

| Module | Stack | Port |
|---|---|---|
| product-service | Spring Boot 3.3, Java 21, Maven | 8080 |
| cart-service | Spring Boot 3.3 + Spring Data Redis | 8080 |
| order-service | Spring Boot 3.3, RestClient | 8080 |
| frontend | Angular 18 (standalone, signals), nginx | 80 |
| redis | redis:7-alpine | 6379 |

## Deploy to minikube
Prerequisites: Docker Desktop (running), minikube, kubectl.

```powershell
.\deploy.ps1
```

It starts minikube, builds all images inside minikube's Docker daemon (Maven and npm run inside
multi-stage Docker builds, so no local JDK/Node is needed), applies `k8s/shopkube.yaml` and opens the shop.

Useful commands:
```powershell
kubectl -n shopkube get pods
kubectl -n shopkube logs deploy/order-service
kubectl -n shopkube scale deploy/cart-service --replicas=3
minikube service frontend -n shopkube --url
kubectl delete namespace shopkube   # remove everything
```

## CI/CD (GitHub Actions)
`.github/workflows/ci-cd.yml` runs on every push and pull request to `main`:

1. **Backend**: checkout, JDK 21, `mvn -B verify` for all three services.
2. **Frontend**: checkout, Node 20, Angular production build.
3. **Deploy to minikube + e2e**: starts minikube on the runner, builds the images, applies
   `k8s/shopkube.yaml`, then lists products, adds to cart and checks out through the gateway,
   asserting the order is CONFIRMED, stock dropped and the cart emptied.
4. **Publish** (push to `main` only): pushes all four images to `ghcr.io/<owner>/shopkube-<service>`
   tagged with the commit SHA and `latest`.

## Run locally without Kubernetes
`mvn package` in this folder builds all three services (root `pom.xml` is an aggregator).
Run product on 8081, cart on 8082 (needs Redis on localhost:6379), order on 8083
(`--server.port=808x`), then `npm install` and `npm start` in `frontend/`, which proxies `/api` to them.

Products and orders are held in memory (reset on restart); carts persist in Redis.
