# Integrations and external dependencies

<!-- Every external API, service, data feed or team this product depends on or serves. -->

| Name | Direction (in / out) | Purpose | Contract / docs | Owner | When it fails | Added by |
| --- | --- | --- | --- | --- | --- | --- |
| Redis (`redis`, ns `shopkube`) | out | auth-service user store | Key-value, shared with cart-service | Repo owner | register/login return 503; `/auth/me` still works | REQ-001 |
| Kubernetes Secret `auth-secrets` | in | JWT signing key, ADMIN credentials | Env vars into auth-service | Repo owner | auth-service refuses to start (AC-13) | REQ-001 |
| nginx `/api/auth` | in | Routes browser calls to auth-service | `frontend/nginx.conf` | Repo owner | Clients get 502 | REQ-001 |
| Kubernetes Secret `redis-auth` | in | Redis password for Redis, auth-service and cart-service | Env `REDIS_PASSWORD` | Repo owner | Redis auth errors: auth 503 on register/login; cart calls fail | REQ-001 |
| Redis call detail | out | auth-service user store calls | `SET NX` / `GET` on `auth:user:*`; timeout 2 s, no in-request retry; see `docs/design/REQ-001/api.md` | Repo owner | 503 `Service unavailable` | REQ-001 |
