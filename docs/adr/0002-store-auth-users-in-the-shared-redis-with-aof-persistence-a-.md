# ADR-0002: Store auth users in the shared Redis with AOF persistence, a PVC and password auth

Status: accepted (2026-12-11 12:58, yogeshfromchennai) · Date: 2026-12-11 · Work item: REQ-001
<!-- Status: proposed → accepted (set by Agentic SDLC when the design gate is approved) → superseded by ADR-nnnn -->

## Context
- The only datastore in `k8s/shopkube.yaml` is `redis:7-alpine` (Deployment, no volume, no password), used by cart-service with keys `cart:<user>`.
- Users must survive pod restarts (REQ-001 AC-15, R1) and registration must be atomic (AC-18). Up to 10,000 users.
- REQ-005 will add PostgreSQL for product-service; it is not built yet.
- Spec Q1 chose "Redis to start".

## Decision drivers
- Smallest change meeting AC-15 and AC-18.
- No new database before REQ-005 settles one.
- Close the open-Redis gap (any pod could write an ADMIN user; spec section 6).

## Options considered
### Option 1: Shared Redis, add AOF (`--appendonly yes`) and a PVC, `requirepass` from a Secret
- Pros: no new service; `SET auth:user:<name> <json> NX` gives atomic create; small manifest change.
- Cons: cart-service must also send the password; cart and auth share one failure and persistence domain; Redis is not a system of record (no schema, no constraints).

### Option 2: Dedicated Redis for auth (own Deployment, PVC, password)
- Pros: isolates users from cart data and cart load; cart-service untouched.
- Cons: one more pod and PVC to run; same Redis limits as Option 1.

### Option 3: PostgreSQL with Spring Data JPA and Flyway
- Pros: real system of record; unique constraint on username; aligns with REQ-005.
- Cons: introduces a database ahead of REQ-005; more manifests, migrations and test setup (H2 or Testcontainers); larger M.

## Decision
We will store users in the existing Redis under `auth:user:<username>`, enable AOF with a PersistentVolumeClaim, and require a password from a Secret for all Redis clients.

## Consequences
- Easier: one datastore to operate; atomic create without locks.
- Harder: cart-service gains a `REDIS_PASSWORD` setting; Redis Deployment uses `Recreate` strategy (RWO volume).
- Follow-up: when REQ-005 brings PostgreSQL, decide whether users move there (would supersede this ADR).

Found in the build (2026-12-14, REQ-001; decision unchanged):
- `maxmemory 64mb` with `noeviction`: when full, registration and login fail (503) and cart writes fail too. The design's 128 Mi is the container limit, not the Redis cap. Watch `used_memory` (runbook R5).
- The password reaches Redis through a file on an in-memory `emptyDir` loaded with `--include`, and `redis-cli` uses `REDISCLI_AUTH`. It is never in argv.
- `deploy.ps1` restarts every deployment, so Redis restarts on each deploy. AOF keeps the data, but each deploy has a short outage.
- NetworkPolicy `redis-allow-auth-cart` limits Redis ingress to auth and cart pods. It is enforced only if the cluster's CNI enforces policies.
- PVC snapshots and AOF files hold password hashes. Restore from backup is untested (runbook).
- Uniqueness is only the `SET NX` on the key. The configured admin name is reserved for register (409), so no one can take it before the seed.
