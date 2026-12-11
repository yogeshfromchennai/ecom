# Data design: REQ-001 KAN-10: Create auth-service with register, login and JWT issuing

<!-- Filled by the design-data-api-designer. Fields also go in docs/product/data.md; the model diagram in
docs/architecture/data-model.md. -->

Option A (ADR-0002): users live in the shared Redis as one JSON string per user. Redis has no schema; the "schema" below is the contract the code enforces.

## Entities and relationships
```mermaid
erDiagram
  USER {
    string username PK "lower-case, BR-1"
    string passwordHash "BCrypt, BR-5"
    set roles "CUSTOMER or ADMIN"
    string createdAt "ISO-8601 UTC"
  }
  CART_ITEM_LIST }o..o| USER : "cart:username, soft link by name, not enforced"
```
JWT is not stored. The cart link is a naming convention only (REQ-002 may use it); no cross-key constraint exists.

## Schema
Key `auth:user:<username>` (username already lower-cased; BR-1 charset `a-z 0-9 . _ -` contains no `:` or whitespace, so no key injection). Value: one JSON string.

| Field | Type | Null | Default | Constraint |
| --- | --- | --- | --- | --- |
| `username` | string | no | none | 3-32 chars, `^[a-z0-9._-]{3,32}$` after lower-casing; equals the key suffix |
| `passwordHash` | string | no | none | BCrypt (`$2a$`/`$2b$`, cost 10-12, 60 chars); never plaintext |
| `roles` | array of string | no | `["CUSTOMER"]` on register | non-empty subset of `CUSTOMER`, `ADMIN`; register always `["CUSTOMER"]` (BR-3), seed `["ADMIN"]` |
| `createdAt` | string | no | now (UTC) | ISO-8601 UTC, informational |

Example value: `{"username":"alice","passwordHash":"$2a$10$...","roles":["CUSTOMER"],"createdAt":"2026-12-11T10:00:00Z"}` (about 200 B; 10,000 users is about 2 MB).

- Uniqueness: the key itself; created only with `SET key value NX` (AC-3, AC-18).
- Size: value under 512 B; the request body cap (1 KB) bounds it.
- No TTL on user keys (retention is until deleted).
- Deserialisation ignores unknown properties, so later optional fields are backward compatible.

## Indexes and queries
| Query | Index | Expected rows |
| --- | --- | --- |
| Register: `SET auth:user:<u> <json> NX` | primary key (hash lookup, O(1)) | 1 write; returns nil if exists (409) |
| Login: `GET auth:user:<u>` | primary key, O(1) | 0 or 1 |
| Admin seed: `SET auth:user:<ADMIN_USERNAME lower> <json> NX` at startup | primary key | 1 write, nil means skip |
| `/auth/me` | none: reads the token only, no Redis call | 0 |

No `KEYS`, `SCAN` or listing: no feature needs one, and `KEYS` would also touch `cart:*`. No secondary indexes.

## Data lifecycle
- Created by: `POST /auth/register` (CUSTOMER) and `AdminSeeder` at startup (ADMIN, optional, AC-14).
- Updated by: nothing. No password change, role change or profile edit exists, so values are immutable after creation.
- Retention and deletion: kept until deleted; no API deletion (spec Q8). Operator deletes with `DEL auth:user:<username>` via `redis-cli` in the Redis pod (auth through `REDISCLI_AUTH`, not `-a`); erasure feature is a follow-up. Hard delete; tokens already issued stay valid up to 1 hour.
- Sensitive fields and protection:
  - `passwordHash`: BCrypt with per-user salt; never serialised into any response DTO, log, error or JWT (BR-5). Reads only inside `UserStore`/`UserService`.
  - `username` (PII): in Redis key and value; logs use a hash of it only (spec section 6).
  - Redis access: `requirepass` from Secret `redis-auth` (ADR-0002); AOF file on the PVC is unencrypted unless the storage class encrypts it (accepted on minikube; operations.md).
  - Backups: the PVC snapshot contains hashes; treat as secret.

## Migrations
No schema migration (new keys only). Redis infrastructure changes, ordered and reversible, in `k8s/shopkube.yaml` (owner: operations.md; listed here because AC-15 depends on them):

1. Expand: create Secrets `redis-auth` (`REDIS_PASSWORD`) and `auth-secrets` (`JWT_SECRET`, `ADMIN_USERNAME`, `ADMIN_PASSWORD`) with `kubectl create secret`. Reversible: `kubectl delete secret`.
2. Add PVC `redis-data` (1 Gi, RWO) and mount at `/data`.
3. Change Redis args to `--appendonly yes --appendfsync everysec`, with the password read from Secret `redis-auth` into a config file on an in-memory `emptyDir` and loaded via `--include` (never argv; operations.md OPS-2); strategy `Recreate`. Locking/downtime: Redis restarts once (seconds); existing `cart:*` keys are lost because no volume existed before (accepted, design README). Rollback: revert manifest; PVC may stay.
4. Migrate: ship cart-service `spring.data.redis.password=${REDIS_PASSWORD:}` in the same `deploy.ps1` run as step 3. Order matters: cart-service without the password fails against a protected Redis, so apply together.
5. Deploy auth-service. First start seeds ADMIN (`SET NX`).
6. Contract: none. No old structure is removed.

Large-table concerns: none (about 10,000 keys, no scans).

## Data quality and consistency
- Validation at the API edge before any Redis call: BR-1 username, BR-2 password (password length check before BCrypt so a 10 MB string is never hashed, 72 cap).
- Atomic create: single `SET ... NX` command, no read-then-write, so two concurrent registers of `bob` give one 201 and one 409 (AC-18). The same call makes the seed idempotent and non-overwriting (AC-12), including with concurrent restarts.
- No transactions needed: one key per operation, immutable values, so no optimistic locking.
- Idempotency: register is not idempotent by design (second call is 409, existing account unchanged, AC-3). Login is a read plus token mint (new token each call, no state). No idempotency keys.
- Case folding: lower-case with `Locale.ROOT` before validation, key and comparison, so `ALICE` and `alice` collide (AC-3).
- Durability: AOF `everysec` gives at most about 1 s of loss on a hard crash; a graceful pod restart loses nothing (AC-15). A registration acknowledged just before a node crash could be lost: accepted for this tier.
- Redis failure: command timeout 2 s, mapped to 503 `Service unavailable` with no partial state (a failed `SET NX` writes nothing).
- Dummy hash: a constant BCrypt hash, computed at startup, is compared when the user is unknown so timing matches BR-4. It is not stored in Redis.
