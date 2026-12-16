# API and integration design: REQ-002 KAN-11: Secure cart and order APIs with JWT and take user from token

<!-- Format: short. Keep this document under 700 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

Errors copy `ApiExceptionHandler.java` (auth), JSON `CartController.java` (BR-5); both override `docs/standards/api.md`.

## Endpoints
nginx adds `/api`.

| Endpoint | Auth | AC |
| --- | --- | --- |
| `GET`,`DELETE /cart/me` | JWT | 1-5 |
| `POST /cart/me/items`, `DELETE /cart/me/items/{productId}` | JWT | 2-5 |
| `POST /orders/me/checkout` | JWT | 7,9,10,13,14,18,19 |
| `GET /orders/me` | JWT | 8 |
| `GET /products`, `/products/{id}` | public | 11 |
| `POST /products/{id}/reserve` | `X-Service-Token` | 4,12 |
| `GET /actuator/health/**` | public | 15 |

Removed: `/cart/{user}...`, `/orders/{user}...` (AC-6).

## Contract
```yaml
openapi: 3.1.0
info: {title: ShopKube shop APIs, version: 2.0.0}
servers: [{url: /api}]
security: [{bearer: []}]
paths:
  /cart/me:
    get: {responses: &cart {'200': {$ref: '#/components/responses/Cart'}}}
    delete: {responses: {'200': {description: Cleared, content: {application/json: {example: {cleared: true}}}}}}
  /cart/me/items:
    post:
      requestBody:
        content:
          application/json:
            schema: {type: object, required: [productId], properties: {productId: &i {type: integer}, qty: *i}}
            example: {productId: 1, qty: 2}
      responses: *cart
  /cart/me/items/{productId}:
    parameters: [&pid {name: productId, in: path, required: true, schema: *i}]
    delete: {responses: *cart}
  /orders/me/checkout:
    post:
      responses:
        '201': {description: Created, content: {application/json: {schema: {$ref: '#/components/schemas/Order'}}}}
  /orders/me:
    get:
      responses:
        '200': {description: Newest first, content: {application/json: {schema: {type: array, items: {$ref: '#/components/schemas/Order'}}, example: []}}}
  /products/{productId}/reserve:
    parameters: [*pid]
    post:
      security: [{service: []}]
      requestBody: {content: {application/json: {schema: {properties: {qty: *i}}, example: {qty: 2}}}}
      responses:
        '200': {description: Updated product, content: {application/json: {example: {id: 1, name: Wireless Headphones, price: 79.99, stock: 23, emoji: "🎧"}}}}
components:
  securitySchemes:
    bearer: {type: http, scheme: bearer, bearerFormat: JWT}
    service: {type: apiKey, in: header, name: X-Service-Token}
  schemas:
    Item:
      required: [productId,name,emoji,price,qty,lineTotal]
      properties: {productId: *i, name: &s {type: string}, emoji: *s, price: &n {type: number}, qty: *i, lineTotal: *n}
    Cart:
      required: [user,items,total]
      properties: {user: *s, items: {type: array, items: {$ref: '#/components/schemas/Item'}}, total: *n}
    Order:
      allOf:
        - {$ref: '#/components/schemas/Cart'}
        - required: [orderId,status,createdAt,servedBy]
          properties: {orderId: *i, status: {const: CONFIRMED}, createdAt: *s, servedBy: *s}
    Error: {required: [error], properties: {error: *s}}
  responses:
    Cart: {description: Caller's cart, content: {application/json: {schema: {$ref: '#/components/schemas/Cart'}, example: {user: alice, items: [], total: 0}}}}
```

## Errors
All use `Error`.

| Status | `error` | When |
| --- | --- | --- |
| 400 | `cart is empty` | AC-9 |
| 400 | `Invalid request` | bad JSON, type or path id |
| 401 | `Unauthorized` (+ `WWW-Authenticate: Bearer`) | missing/bad credential, AC-14 |
| 403 | `Forbidden` | user JWT on reserve |
| 404 | `unknown product` / `product not found` | cart add / reserve, checkout |
| 404 | `Not found` | unmapped path with JWT (AC-6) |
| 405 / 415 | `Method not allowed` / `Unsupported media type` | standard |
| 409 | `only N left of <name>` | AC-10 |
| 500 | `Internal server error` | unhandled |
| 502 | `cart unavailable` / `reservation failed` | AC-13, AC-18 |

`GET /products/{id}` keeps empty 404s.

## Behaviour
- Authentication: BR-1, BR-2; `Authorization` header only; checked before routing and validation.
- Chain (`auth-service/.../web/SecurityConfig.java`): stateless, CSRF off, `ERROR` dispatch permitted, unlisted requests need authentication (old routes: 404, not 403).
- Public routes ignore `Authorization`.
- Reserve with `Authorization`: `X-Service-Token` ignored (bad JWT 401, valid 403). Without it: correct token accepted, else 401.
- Idempotency: none; `qty` defaults to 1, adds increment, concurrent checkouts each create orders. No client auto-retry. A 502 may leave stock reserved (K1).
- Pagination, limits: n/a: array kept (BR-5); no new limits.
- Compatibility: breaking, unversioned (AC-6, Q1(a)).
- Code PR adds these to `docs/api/openapi.yaml`.

## Integrations
Order calls: 2 s connect/read timeout; no retry or circuit breaker.

| Call (header) | Result → caller |
| --- | --- |
| `GET /cart/me` (incoming `Authorization`) | 401 → 401; other non-2xx, timeout, connection error, unreadable or no body → 502 `cart unavailable` |
| `POST /products/{id}/reserve`, per item (`X-Service-Token` only) | 409/404 → same status and message; other failure → 502 `reservation failed`. First failure stops: no order, cart kept |
| `DELETE /cart/me`, after recording order (`Authorization`) | any failure → still 201, logged (AC-19) |
| cart → `GET /products/{id}` (none) | unchanged, no explicit timeout: 404 on add → `unknown product`; else 500 |
