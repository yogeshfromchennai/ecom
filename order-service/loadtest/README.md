# TEST-1: cart and checkout load test (REQ-002)

A person runs `load-test.ps1` by hand against a local or minikube shop. It is not run in CI and never against production.

## Targets (spec NFR-1, test plan)

| Scenario | Load | Target |
| --- | --- | --- |
| Cart (`GET`, add, remove on `/cart/me`) | 20 users, 10 req/s, 5 min (after a 15 s warm-up) | p95 < 300 ms, no failed requests |
| Checkout (`POST /orders/me/checkout`) | 160 one-unit checkouts, 10 req/s | p95 < 1 s, no failed requests |

Exit code: `0` all met, `1` a target missed (the script lists which), `2` the test could not run.

## Before you run

1. Deploy as in `docs/runbooks/cart-order-jwt.md`. Replicas unchanged. Use freshly deployed product-service. It seeds six products with stock 25, 12, 8, 40, 60 and 18 (163 in all); no single product holds 160, so the script reads `GET /products` and spreads the 160 one-unit checkouts over the products by their real stock. One full run consumes 160 of the 163 units. Before creating anything, the script checks the total stock and exits `2` with a message if it is below the planned checkouts (for example after a previous run): reset by redeploying product-service (`kubectl --context minikube -n shopkube rollout restart deploy/product-service`), then run again. `-ProductIds 1,2` limits the run to those products.
2. Port-forward the services directly, not through nginx (nginx rate-limits register and login). One window each:
   ```
   kubectl --context minikube -n shopkube port-forward svc/auth-service 8081:8080
   kubectl --context minikube -n shopkube port-forward svc/cart-service 8082:8080
   kubectl --context minikube -n shopkube port-forward svc/order-service 8083:8080
   kubectl --context minikube -n shopkube port-forward svc/product-service 8084:8080
   ```
3. Optional: `$env:LOADTEST_PASSWORD = '<8-72 chars, a letter and a digit>'`. If unset, a random one is made for the run. It is never printed. Tokens come from `POST /auth/login` and stay in memory; they are never printed or written.

## Run

```
powershell -ExecutionPolicy Bypass -File order-service/loadtest/load-test.ps1
```

Other URLs: `-AuthUrl`, `-CartUrl`, `-OrderUrl`, `-ProductUrl` (or `LOADTEST_AUTH_URL`, `LOADTEST_CART_URL`, `LOADTEST_ORDER_URL`, `LOADTEST_PRODUCT_URL`). Non-loopback hosts need `-AllowNonLocalHost` and must resolve only to private IPv4 addresses. A short trial run (`-CartSeconds 10 -CheckoutRounds 1`) prints `NOTE: reduced load` and does not count as TEST-1.

## What it does

Stock pre-flight (`GET /products`), smoke (register, login, read cart), then register 20 throwaway users `lt-<run id>-uN`, log each in, warm up, run the cart phase, then 8 checkout rounds (each round adds one unit to every cart, untimed, then every user checks out once). Latency is client-side, open loop (a slow response does not delay later requests), p95 by nearest rank.

## Cleanup

The users cannot be deleted through the API, and checkouts create orders and use stock. Redeploy product-service to reset stock, and remove the users:

```
kubectl --context minikube -n shopkube exec deploy/redis -- sh -c 'redis-cli --scan --pattern auth:user:lt-* | xargs -r redis-cli del'
```

There are no inner double quotes on purpose: Windows PowerShell 5.1 drops them. To verify, scan again; it must print nothing:

```
kubectl --context minikube -n shopkube exec deploy/redis -- redis-cli --scan --pattern auth:user:lt-*
```
