# API reference: ShopKube (auth, cart, orders, products)

Reference: `docs/api/openapi.yaml` (hand-written; services do not generate OpenAPI). Auth part updated for REQ-001, shop part for REQ-002.
Update it in the same change as any endpoint, status or message change (`docs/standards/api.md`).

## Endpoints (through nginx, under `/api`)

| Method | Path | Auth | Purpose | Success |
| --- | --- | --- | --- | --- |
| POST | `/api/auth/register` | none | Create a CUSTOMER account | 201 |
| POST | `/api/auth/login` | none | Get a JWT (1 hour) | 200 |
| GET | `/api/auth/me` | Bearer JWT | Current user from the token | 200 |
| GET, DELETE | `/api/cart/me` | Bearer JWT | Get or empty the caller's cart | 200 |
| POST | `/api/cart/me/items` | Bearer JWT | Add a product | 200 |
| DELETE | `/api/cart/me/items/{productId}` | Bearer JWT | Remove a product | 200 |
| POST | `/api/orders/me/checkout` | Bearer JWT | Turn the cart into an order | 201 |
| GET | `/api/orders/me` | Bearer JWT | List the caller's orders, newest first | 200 |
| GET | `/api/products`, `/api/products/{productId}` | none | List or get products | 200 |
| POST | `/api/products/{productId}/reserve` | `X-Service-Token` | Reserve stock (order-service only; nginx strips the header, so a browser gets 401 or 403) | 200 |

The cart and order owner is the token `sub`; there is no user id in the path. The old `/cart/{user}...` and `/orders/{user}...` routes are removed: 404 `Not found` with a token, 401 without one (REQ-002 AC-3, AC-6). This is a breaking, unversioned change.

Status codes for the shop routes: 401 `Unauthorized` (missing, bad or expired token; `WWW-Authenticate: Bearer`), 403 `Forbidden` (user token on reserve), 404 (unknown product, or an old route with a token), 400 `cart is empty`, 409 `only N left of <name>`, 502 `cart unavailable` or `reservation failed` (checkout). Contract: `docs/api/openapi.yaml`.

Cluster-internal only, not routed by nginx: `/actuator/health/liveness`, `/actuator/health/readiness`, `/actuator/metrics/**`.

## Try it (minikube, PowerShell)

```powershell
kubectl -n shopkube port-forward svc/frontend 8081:80   # keep this window open
$base = 'http://localhost:8081/api'
$body = '{"username":"alice","password":"Passw0rdX"}'
Invoke-RestMethod "$base/auth/register" -Method Post -ContentType 'application/json' -Body $body   # 201; 409 on a repeat
$login = Invoke-RestMethod "$base/auth/login" -Method Post -ContentType 'application/json' -Body $body
$h = @{ Authorization = "Bearer $($login.token)" }
Invoke-RestMethod "$base/auth/me" -Headers $h                                                      # roles: CUSTOMER
Invoke-RestMethod "$base/cart/me/items" -Method Post -Headers $h -ContentType 'application/json' -Body '{"productId":1,"qty":2}'
Invoke-RestMethod "$base/orders/me/checkout" -Method Post -Headers $h                              # 201
```

Errors are `{"error": "<message>"}`. Branch on the status code; the message text is for people. Product `GET /products/{id}` keeps an empty 404 body.

## Differences from the design (`docs/design/REQ-001/api.md`, `docs/design/REQ-002/api.md`)

| Area | Design | As built | Note |
| --- | --- | --- | --- |
| Endpoints, statuses, error texts | as in design | as in design | No behavioural difference found |
| Actuator exposure | health only (OPS-5) | health and metrics (REL-7) | Cluster-internal; nginx does not route `/actuator`. Plan: `docs/plan/REQ-001/README.md` |
| Admin username on register | not stated (SEC-3 adds 409) | 409 even before the seed | Intended (SEC-3); recorded here so QA does not treat it as a bug |
| Spring Boot | 3.3.5 | 3.3.13 | Not an API change; see `docs/architecture/overview.md` |
| Shop contract (REQ-002) | api.md Contract block | same, with shared `Cart`, `Unauthorized`, `InvalidRequest` responses and explicit 400/415 on `getProduct`, `reserveStock` | Contract detail only, no behaviour change |

## Not part of this contract

- Refresh, logout, revocation, password reset and admin endpoints (out of scope, REQ-001 spec section 2).
