# Operational design: REQ-001 KAN-10: Create auth-service with register, login and JWT issuing

<!-- Format: short. Keep this document under 700 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

Option A (README), ADR-0001, ADR-0002. Dated 2026-12-11.

## Work to build
- OPS-1: `auth-service/Dockerfile` (copy of `cart-service/Dockerfile`), module in root `pom.xml`, `auth-service` added to the service loop in `deploy.ps1` and in `.github/workflows/ci-cd.yml` image build (AC-17).
- OPS-2: `k8s/shopkube.yaml`: auth-service Deployment + Service (1 replica, probes, 100m/256-512Mi); Redis change: `strategy: Recreate`, 1 Gi PVC `redis-data` mounted at `/data`, the password is written from Secret `redis-auth` to a config file on an in-memory `emptyDir` and loaded with `redis-server --include <file>` (not argv), by `sh -c 'printf "requirepass %s\n" "$REDIS_PASSWORD" > /run/redis/auth.conf && exec redis-server --include /run/redis/auth.conf --appendonly yes --appendfsync everysec'` (see `k8s/shopkube.yaml`, T10); readiness probe and `redis-cli` use `REDISCLI_AUTH`. Built in T10.
- OPS-3: `frontend/nginx.conf`: `location /api/auth` with the same rewrite and `proxy_pass http://auth-service:8080;` (AC-16). Add `client_max_body_size 1k;` in that location.
- OPS-4: `cart-service` `application.properties`: `spring.data.redis.password=${REDIS_PASSWORD:}`; cart Deployment env `REDIS_PASSWORD` from Secret `redis-auth`.
- OPS-5: auth-service `application.properties` with env-backed settings below, `server.tomcat.max-http-form-post-size`/max request size 1 KB, Redis timeout 2 s, actuator exposure limited to `health,metrics` (REL-7) with probes enabled. The security chain permits `/actuator/health/**` and `/actuator/metrics/**` (cluster-internal only; nginx never routes `/actuator`) and denies all other `/actuator/**`.
- OPS-6: startup checks: refuse to start on missing, under-32-byte or placeholder `JWT_SECRET` (AC-13, SEC-2; distinct messages, key never echoed); admin seed logs (AC-12, AC-14). Never log values.
- OPS-7: structured audit log events (table below), with username hash (HMAC-SHA256 keyed from `JWT_SECRET`, truncated; SEC-8; rotating the secret changes the hashes) and request id (MDC); no body, header or token logging (AC-8).
- OPS-8: Micrometer counters `auth.register{outcome}`, `auth.login{outcome}`, `auth.me.rejected`, timer `auth.bcrypt`; Redis-failure counter `auth.store.errors`.
- OPS-9: `docs/runbooks` or README section `Secrets`: `kubectl create secret` commands (no values in git) and `.env.example` entries.

## Deployment
- Runs in minikube namespace `shopkube`; one new Deployment `auth-service`, ClusterIP Service `auth-service:8080`; Redis gains a PVC. No Ingress change: nginx (frontend pods) is the only entry.
- Order matters: create Secrets, then `deploy.ps1`. Missing `redis-auth` leaves cart-service and redis in `CreateContainerConfigError`; missing `auth-secrets` leaves only auth-service down.
- Redis uses `Recreate` (one RWO volume, avoids two pods on one AOF file). One short Redis outage during rollout; carts reset once (README, accepted).
- `deploy.ps1` runs `rollout restart deployment`, which restarts Redis on every deploy; AOF makes this safe.

```mermaid
flowchart LR
  N[nginx x2] -->|/auth/*| A[auth-service x1]
  A --> R[(redis + AOF)]
  CS[cart-service x2] --> R
  R --- V[(PVC redis-data 1Gi)]
  S1[[auth-secrets]] -.-> A
  S2[[redis-auth]] -.-> A & CS & R
```

## Configuration and secrets
| Setting | Default | Secret? | Where set |
| --- | --- | --- | --- |
| `JWT_SECRET` (32+ bytes, not a placeholder; SEC-2) | none; startup fails | yes | Secret `auth-secrets` |
| `ADMIN_USERNAME`, `ADMIN_PASSWORD` | unset: no admin, one warning | yes | Secret `auth-secrets` (optional keys) |
| `REDIS_PASSWORD` | empty (local dev) | yes | Secret `redis-auth`, read by redis, auth, cart |
| `REDIS_HOST` | `localhost`; `redis` in k8s | no | Deployment env |
| `JWT_TTL_SECONDS` | 3600 (BR-6) | no | Deployment env |
| `BCRYPT_COST` | 10 (range 10-12) | no | Deployment env |
| `REDIS_TIMEOUT_MS` | 2000 | no | Deployment env |

Create: `kubectl -n shopkube create secret generic auth-secrets --from-literal=JWT_SECRET=<random 48 bytes> --from-literal=ADMIN_USERNAME=<u> --from-literal=ADMIN_PASSWORD=<p>` and `... create secret generic redis-auth --from-literal=REDIS_PASSWORD=<random>`. Secrets are never in git, images or process args: Redis reads its password from a config file on an in-memory volume (`--include`), `redis-cli` uses `REDISCLI_AUTH`, and `kubectl describe` shows only Secret references.

## Observability
- Logs (stdout, JSON, INFO; WARN for failures): events `register`, `login`, `me_rejected`, `admin_seed`, `startup_refused`, `store_error`. Fields: timestamp, event, outcome, usernameHash, requestId. Login failure carries no reason (BR-4). No passwords, hashes, tokens, key, Authorization header, raw usernames.
- Metrics (OPS-8): RED per endpoint from Micrometer `http.server.requests` (rate, errors, duration); business: login success ratio against the spec metric (register/login succeed 100%). Reachable with `kubectl exec ... curl localhost:8080/actuator/metrics/...`; only `health` and `metrics` are exposed and nginx does not route `/actuator`, so they are cluster-internal. No Prometheus in the cluster today: n/a until one exists.
- Traces: n/a: no tracing stack; `requestId` (from `X-Request-Id` set by nginx or generated) correlates logs.
- Alerts: no alert manager exists; thresholds below are checked by hand via `kubectl logs` until one is added.

| Alert | Threshold | Who | Runbook |
| --- | --- | --- | --- |
| auth-service not ready | over 2 min | repo owner | R1 |
| `store_error` / 503 on register or login | over 5 in 5 min | repo owner | R2 |
| login failure rate | over 50% for 10 min (guessing, R3) | repo owner | R3 |
| `startup_refused` | any | repo owner | R4 |
| Redis memory over 80% of 128 Mi | any | repo owner | R5 |

## Performance and scaling
- Load: 10 req/s register/login, up to 10,000 users, about 2 MB in Redis. Targets: p95 under 500 ms register/login, under 100 ms `/auth/me` (NFR).
- Bottleneck: BCrypt CPU (about 60-100 ms at cost 10). One pod at 100m CPU request may throttle near 10 req/s; set CPU limit unset (matches other services) and watch `auth.bcrypt`.
- Stateless (token in header, users in Redis): can scale to more replicas by editing `replicas`; spec fixes 1. No caching. Redis stays single and shared; raise its 128 Mi limit if memory alert fires.

## Reliability and recovery
- Failure modes:
  - Redis down or slow (over 2 s): 503 on register/login; `/auth/me` keeps working; readiness stays up (token checks need no Redis); recovers when Redis returns.
  - Partial write: none, `SET NX` is one atomic command (AC-18).
  - auth-service restart: users persist (AC-15), tokens stay valid (key from Secret); RTO under 60 s.
  - Redis restart: AOF replay (`appendfsync everysec`) loses at most about 1 s of writes.
  - Wrong or missing Secret: pod fails fast with a clear log (AC-13).
  - Rotated `JWT_SECRET`: all tokens invalid (accepted); `usernameHash` changes, so R3 correlation restarts.
- Backups and restore: none automatic. Manual: `kubectl -n shopkube exec deploy/redis -- sh -c 'redis-cli -a "$REDIS_PASSWORD" --scan --pattern "auth:user:*"'` for a key list, and copy `/data/appendonlydir` with `kubectl cp`. Minikube delete destroys the PVC (accepted for local).
- RPO / RTO: RPO about 1 s on crash, 0 on clean restart; RTO under 60 s pod, about 2 min Redis.
- Runbook:
  - R1 not ready: `kubectl -n shopkube describe pod -l app=auth-service`. `CreateContainerConfigError`: a Secret is missing, create it, then `kubectl rollout restart deploy/auth-service`.
  - R2 503: `kubectl -n shopkube get pod -l app=redis`, check `logs deploy/redis`, check PVC bound. Wrong password in a Secret: fix it and restart redis, auth-service and cart-service together.
  - R3 guessing: find the pattern in logs by usernameHash; nginx `limit_req` (5 r/s per IP, burst 10, 429) is the gateway-level mitigation, not in-service; for distributed guessing block at the network or take the service down: `kubectl scale deploy/auth-service --replicas=0`.
  - R4 startup refused: `JWT_SECRET` unset, under 32 bytes or a placeholder; recreate the Secret and restart.
  - R5 memory: check `redis-cli info memory`; raise the limit in the manifest.
  - Rollback: delete auth-service Deployment, revert nginx route and cart property; keep or delete `auth:user:*` keys.
