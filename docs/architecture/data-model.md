# Data model

<!-- Product-wide entity-relationship model. The design-data-api-designer updates it; fields and their sensitivity
are in docs/product/data.md. -->

Stores: Redis (`redis`, ns `shopkube`) holds cart data and auth users under separate key prefixes. Product and order data are not modelled here yet.

```mermaid
erDiagram
  USER {
    string username PK "key auth:user:username, lower-case"
    string passwordHash "BCrypt"
    set roles "CUSTOMER or ADMIN"
    string createdAt "ISO-8601 UTC"
  }
  CART {
    string user "key cart:user"
  }
  USER ||..o| CART : "same name by convention, not enforced"
```

Added by REQ-001: `USER` (one JSON string per key, created with `SET NX`). Details: `docs/design/REQ-001/data.md`.
