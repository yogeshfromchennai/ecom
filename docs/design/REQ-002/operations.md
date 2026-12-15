# Operational design: REQ-002 KAN-11: Secure cart and order APIs with JWT and take user from token

<!-- Format: short. Keep this document under 700 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

Option A, ADR-0003, ADR-0004. 2026-12-14. Assumes Q1 (b).

## Work to build
- OPS-1: `JWT_SECRET` setting and startup check in cart, order, product (AC-16).
- OPS-2: `RESERVE_SERVICE_TOKEN` setting and same check in order, product.
- OPS-3: `k8s/shopkube.yaml` `secretKeyRef` env (table below).
- OPS-4: `k8s/check-manifest.ps1`: require those refs; `service-credentials` in no other Deployment.
- OPS-5: `deploy.ps1`: require `service-credentials`/`RESERVE_SERVICE_TOKEN`.
- OPS-6: `ci-cd.yml`: masked random credential; e2e on tokens and `me` routes without `set -x`; 401/403 checks; fail on token or key in logs.
- OPS-7: `auth_rejected`, `reserve_denied` logs.
- OPS-8: `checkout`, `cart_clear_failed` logs.
- OPS-9: `startup_refused` log.
- OPS-10: `requestId` (accept safe `X-Request-Id` or generate); order forwards it.
- OPS-11: docs: `docs/runbooks/auth-service.md`, `README.md`, `.env.example` (three modules), `frontend/proxy.conf.json` note.

## Deployment
- No new service, volume or NetworkPolicy; nginx: SEC-6.
- **Hold the PR** (`auto_merge: true` in `sdlc.config.yaml`): before the PR stage a human sets it `false` and keeps the PR draft. Stack REQ-003 on this branch; merge both to `main` together.

Rollout:
1. Create the Secret: `New-ShopSecret service-credentials @{ RESERVE_SERVICE_TOKEN = New-RandomHex 48 }` (functions in the runbook).
2. Run `deploy.ps1`. Brief checkout failures; old open routes serve until old pods stop.
3. Once, afterwards, delete old carts (R1; irreversible; not part of `deploy.ps1`):
```powershell
kubectl -n shopkube exec deploy/redis -- redis-cli eval "local k=redis.call('keys','cart:*') for _,v in ipairs(k) do redis.call('del',v) end return #k" 0
```
4. Smoke test: log in, add, check out; no token 401; user token on reserve 403.

## Configuration and secrets
Both: 32+ bytes, no placeholder, no default (startup fails); never in git, images, arguments or logs. Local runs export them.
SEC-4: ASCII, ≠`JWT_SECRET`.

| Setting | Secret? | Where set |
| --- | --- | --- |
| `JWT_SECRET` | yes | `auth-secrets`: cart, order, product (auth unchanged) |
| `RESERVE_SERVICE_TOKEN` | yes | `service-credentials`: order, product |

## Observability
- JSON logs: time, service, event, outcome, requestId; `usernameHash` (as `UsernameHasher`) once a user is verified.
- `auth_rejected` (cart, order, product): `no_credentials`, `bad_token`, `bad_service_token`; never in the response.
- `reserve_denied` (product): user token.
- `checkout` (order): `confirmed`, `empty_cart`, `insufficient_stock`, `token_rejected`, `cart_unavailable`, `reservation_failed`, `service_credential_rejected`; plus `orderId`, `downstreamStatus`, `durationMs`.
- `cart_clear_failed` (order): `orderId`, `downstreamStatus`. `startup_refused`: setting name only.
- Never log tokens, auth headers, keys, raw usernames, or downstream bodies or exception messages.
- Metrics: no endpoint (BR-3 denies `/actuator/metrics`; nothing scrapes it). Rate, errors, duration come from events; success metric from OPS-6.
- Traces: n/a: no tracing; `requestId` correlates.
- Alerts: no alert manager; repo owner checks logs by hand.

Alert thresholds (runbook ID):
- `service_credential_rejected`, `cart_clear_failed`: any (R6, R9).
- `token_rejected`, `cart_unavailable`, `reservation_failed`: over 3 in 5 min (R7, R8, R8).
- `auth_rejected` over 50 in 5 min; any `reserve_denied` (R10).
- `startup_refused` any; not ready over 2 min (R11).

## Performance and scaling
- Spec NFR targets at 10 req/s; local token check; no new caching; replicas unchanged.
- Bottleneck: sequential checkout calls; a cold JVM (100m CPU) may exceed 2 s after restart.

## Reliability and recovery
- **Riskiest:** order and product hold different credentials: every checkout 502, probes green. Differing `JWT_SECRET`: 401.
- Cart or product down or slow: 502, cart kept (AC-18).
- Reserve applied but timed out, or a later item fails: stock lost until product restarts (K1).
- Cart clear fails: order stands; a second checkout orders twice.
- Missing Secret: new pods `CreateContainerConfigError`; old ones keep serving, reserve open.
- Backups: unchanged (runbook "Backup").
- RPO / RTO: carts as REQ-001; orders and stock lost on restart; pod RTO about 2 min.

Runbook (namespace `shopkube`):
- R6: `kubectl -n shopkube rollout restart deploy/order-service deploy/product-service` (loses orders, resets stock). Still failing: recreate the Secret, restart.
- R7: restart auth, cart, order, product (also after changing `JWT_SECRET`).
- R8: check cart, product, redis pods and logs by `requestId`.
- R9: shopper clears the cart; no second checkout.
- R10: find the source (old client?). Leaked credential: recreate, then R6.
- R11: `describe pod`, logs; fix the Secret, restart.

Rollback: `git revert` REQ-002 **and** REQ-003, then `deploy.ps1` (no `rollout undo`: tag `1.0` is rebuilt). Deleted carts are not restored; reserve is open again.
