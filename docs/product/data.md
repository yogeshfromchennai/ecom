# Data dictionary

<!-- Every stored entity and field, who owns it, how sensitive it is and how long it is kept.
Specs add new fields here in the Requirements stage. Sensitivity: public / internal / PII / financial / secret. -->

| Entity | Field | Type | Required | Rules | Sensitivity | Owner | Retention | Added by |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| User | username | string | yes | 3-32 chars, unique, lower-cased | PII | auth-service | Until account deleted (no deletion in REQ-001) | REQ-001 |
| User | passwordHash | string (BCrypt) | yes | Never returned or logged | secret | auth-service | As above | REQ-001 |
| User | roles | set of CUSTOMER / ADMIN | yes | Register gives CUSTOMER; ADMIN only by seed | internal | auth-service | As above | REQ-001 |
| User | createdAt | string (ISO-8601 UTC) | yes | Set at creation, never updated; informational | internal | auth-service | As above | REQ-001 |
| User (storage) | Redis key `auth:user:<username>` | JSON string | yes | One key per user, created with `SET NX`; no TTL; value under 512 B | PII | auth-service | As above | REQ-001 |
| JWT (not stored) | sub, roles, iat, exp | HS256 token | n/a | Returned by login only; `exp` = `iat` + 1 h; never logged | secret while valid | auth-service | 1 hour | REQ-001 |
| Web session (browser) | token, username, expiresAt | strings in memory and `sessionStorage` | no | Never in `localStorage`, cookies, URLs or logs | secret (token), PII (username) | frontend | Until logout, 401, expiry or tab close | REQ-003 |
| Cart (storage) | Redis hash `cart:<username>`: productId -> qty | hash of integers | no | Owner is the token `sub` | PII (linked to username) | cart-service | No TTL; until cleared or checked out | REQ-002 |
| Order (in memory) | orderId, user, items, total, status, createdAt, servedBy | record | yes | `user` is the token `sub`; visible to that user only | PII (linked to username) | order-service | Lost on order-service restart; no deletion path | REQ-002 |
