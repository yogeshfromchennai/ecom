# Data model

<!-- Product-wide entity-relationship model. The design-data-api-designer updates it; fields and their sensitivity
are in docs/product/data.md. -->

Stores: Redis (`redis`, ns `shopkube`) holds cart data and auth users under separate key prefixes. Product and order data are not modelled here yet (orders and stock are in memory). Updated 2026-12-16 for REQ-002.

```mermaid
erDiagram
  USER {
    string username PK "key auth:user:username, lower-case, 3-32 chars"
    string passwordHash "BCrypt, cost 10-12"
    set roles "CUSTOMER or ADMIN"
    string createdAt "ISO-8601 UTC"
  }
  CART {
    string user "key cart:user"
  }
  USER ||..o| CART : "same name by convention, not enforced"
```

## Redis keys
| Key pattern | Value | Written by | TTL | Notes |
| --- | --- | --- | --- | --- |
| `auth:user:<username>` | JSON string (`USER`) | `POST /auth/register` (CUSTOMER); admin seed at startup (ADMIN) | none | Created only with `SET NX`; never updated |
| `cart:<user>` | Redis hash (cart items) | cart-service | none | `<user>` is the token `sub`, the lower-case username (REQ-002). Keys from before REQ-002 were deleted at rollout (SEC-11). Separate prefix; no key clash with `auth:user:*` |

Stored user example (about 200 bytes):

```json
{"username":"alice","passwordHash":"$2a$10$...","roles":["CUSTOMER"],"createdAt":"2026-12-14T10:00:00Z"}
```

- `USER` is one JSON string per key; a stored record is rejected on read unless its `username` matches its key.
- The JWT is not stored. Field rules and sensitivity: `docs/product/data.md`. Design detail: `docs/design/REQ-001/data.md`.
- Operator deletion only (no API): `DEL auth:user:<username>` in the Redis pod (`docs/runbooks/auth-service.md`).
