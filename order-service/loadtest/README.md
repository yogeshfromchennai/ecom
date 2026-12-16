# TEST-1: cart and checkout load test (REQ-002)

A person runs `load-test.ps1` by hand against a local or minikube shop. It is not run in CI and never against production.

## Targets (spec NFR-1, test plan)

| Scenario | Load | Target |
| --- | --- | --- |
| Cart (`GET`, add, remove on `/cart/me`) | 20 users, 10 req/s, 5 min (after a 15 s warm-up) | p95 < 300 ms, no 5xx |
| Checkout (`POST /orders/me/checkout`) | 160 one-unit checkouts, 10 req/s | p95 < 1 s, no 5xx |

Exit code: `0` all met, `1` a target missed (the script lists which), `2` the test could not run.

## Before you run

1. Deploy as in `docs/runbooks/cart-order-jwt.md`. Replicas unchanged. Use freshly deployed product-service (stock 163 for the product), because 160 checkouts consume 160 units. A 409 `only N left` shows as a failed checkout.
2. Port-forward the services directly, not through nginx (nginx rate-limits register and login). One window each:
   ```
   kubectl --context minikube -n shopkube port-forward svc/auth-service 8081:8080
   kubectl --context minikube -n shopkube port-forward svc/cart-service 8082:8080
   kubectl --context minikube -n shopkube port-forward svc/order-service 8083:8080
   ```
3. Optional: `$env:LOADTEST_PASSWORD = '<8-72 chars, a letter and a digit>'`. If unset, a random one is made for the run. It is never printed. Tokens come from `POST /auth/login` and stay in memory; they are never printed or written.

## Run

```
powershell -ExecutionPolicy Bypass -File order-service/loadtest/load-test.ps1
```

Other URLs: `-AuthUrl`, `-CartUrl`, `-OrderUrl` (or `LOADTEST_AUTH_URL`, `LOADTEST_CART_URL`, `LOADTEST_ORDER_URL`). Non-loopback hosts need `-AllowNonLocalHost` and must resolve only to private IPv4 addresses. A short trial run (`-CartSeconds 10 -CheckoutRounds 1`) prints `NOTE: reduced load` and does not count as TEST-1.

## What it does

Smoke (register, login, read cart) then register 20 throwaway users `lt-<run id>-uN`, log each in, warm up, run the cart phase, then 8 checkout rounds (each round adds one unit to every cart, untimed, then every user checks out once). Latency is client-side, open loop (a slow response does not delay later requests), p95 by nearest rank.

## Cleanup

The users cannot be deleted through the API, and checkouts create orders and use stock. Redeploy product-service to reset stock, and remove the users:

```
kubectl --context minikube -n shopkube exec deploy/redis -- sh -c 'redis-cli --scan --pattern "auth:user:lt-*" | xargs -r redis-cli del'
```
