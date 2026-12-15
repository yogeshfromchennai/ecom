# Integrations and external dependencies

<!-- Every external API, service, data feed or team this product depends on or serves. -->

| Name | Direction (in / out) | Purpose | Contract / docs | Owner | When it fails | Added by |
| --- | --- | --- | --- | --- | --- | --- |
| Redis (`redis`, ns `shopkube`) | out | auth-service user store | Key-value, shared with cart-service | Repo owner | register/login return 503; `/auth/me` still works | REQ-001 |
| Kubernetes Secret `auth-secrets` | in | JWT signing key, ADMIN credentials | Env vars into auth-service; `JWT_SECRET` also into cart, order and product services (REQ-002) | Repo owner | Services needing it refuse to start (REQ-001 AC-13, REQ-002 AC-16) | REQ-001 |
| nginx `/api/auth` | in | Routes browser calls to auth-service | `frontend/nginx.conf` | Repo owner | Clients get 502 | REQ-001 |
| Kubernetes Secret `redis-auth` | in | Redis password for Redis, auth-service and cart-service | Env `REDIS_PASSWORD` | Repo owner | Redis auth errors: auth 503 on register/login; cart calls fail | REQ-001 |
| order-service to cart-service | out | Read and clear the caller's cart at checkout | HTTP; forwards the caller's `Authorization` header; 2 s timeout (REQ-002) | Repo owner | Read: 401 passed to caller, timeout or 5xx 502. Clear after the order is recorded: order still succeeds | REQ-002 |
| order-service to product-service reserve | out | Take stock at checkout | HTTP, service-only; 2 s timeout, no retry (REQ-002) | Repo owner | 409 passed to caller; 401, 403, timeout or 5xx 502; cart kept | REQ-002 |
| cart-service to product-service `GET /products/{id}` | out | Product check and prices for carts | HTTP, public | Repo owner | Cart reads and adds fail | REQ-002 |
| nginx `/api/cart/me*`, `/api/orders/me*` | in | Web UI calls for the caller's own cart and orders, with bearer token | REQ-002 | Repo owner | 401 logs the UI out; other errors are shown and the session is kept | REQ-003 |
| Redis call detail | out | auth-service user store calls | `SET NX` / `GET` on `auth:user:*`; timeout 2 s, no in-request retry; see `docs/design/REQ-001/api.md` | Repo owner | 503 `Service unavailable` | REQ-001 |
