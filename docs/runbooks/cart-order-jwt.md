# Runbook: cart, order and product token checks (REQ-002, OPS-11)

<!-- Format: short. Keep this document under 1,500 words. -->

For the repo owner on minikube, namespace `shopkube`. PowerShell, from the repo root. Updated 2026-12-16. Auth, Redis, backup and the `New-ShopSecret` and `New-RandomHex` functions: `docs/runbooks/auth-service.md`. Settings: `.env.example` in each service. Never put a real value in git, chat, logs or a ticket.

## Secrets

| Secret | Key | Read by | Rule |
| --- | --- | --- | --- |
| `auth-secrets` | `JWT_SECRET` | auth, cart, order, product | One value for all four; 32+ bytes, random, not a placeholder |
| `service-credentials` | `RESERVE_SERVICE_TOKEN` | order, product only | 32+ bytes, visible ASCII (hex is fine), not a placeholder, not `JWT_SECRET`. No other Deployment may read it (`k8s/check-manifest.ps1`) |

Create `service-credentials` before the deploy (load the functions first, see the auth runbook). Use `create`, not `apply`:

```powershell
New-ShopSecret service-credentials @{ RESERVE_SERVICE_TOKEN = New-RandomHex 48 }
kubectl -n shopkube describe secret service-credentials   # names and keys, no values
```

## Local run

The apps do not read `.env` files: export the variables in the session that starts each service. Cart, order and product refuse to start without `JWT_SECRET`; order and product also need `RESERVE_SERVICE_TOKEN`. The messages name the setting, never the value. Leave the `.env.example` values blank or replace them with random ones: the files hold no usable value.

```powershell
$b = New-Object byte[] 48; [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b)
$env:JWT_SECRET = -join ($b | ForEach-Object { $_.ToString('x2') })            # same in all four services
$b = New-Object byte[] 48; [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b)
$env:RESERVE_SERVICE_TOKEN = -join ($b | ForEach-Object { $_.ToString('x2') })  # order and product only
```

## Rollout

1. Create `service-credentials` (and the other two Secrets if new).
2. `powershell -ExecutionPolicy Bypass -File deploy.ps1`. It stops before building if a Secret or key is missing. Expect brief checkout failures; the old open routes serve until the old pods stop.
3. Once, right after the pods are Ready, delete the old carts (SEC-11). Old carts were saved under typed names, so a user who registers that name would see them. Irreversible; not part of `deploy.ps1`; touches only `cart:*`. It also deletes carts the new code made since the deploy, so run it at once to keep that window short:

```powershell
kubectl -n shopkube exec deploy/redis -- redis-cli eval "local k=redis.call('keys','cart:*') for _,v in ipairs(k) do redis.call('del',v) end return #k" 0
```

The result is the number of carts deleted. The Redis container holds the password (`REDISCLI_AUTH`), so none is typed.

4. Orders and stock live in memory: restarting order-service loses orders; restarting product-service resets stock.
5. Smoke test (below).

## Smoke test

Window 2: `kubectl -n shopkube port-forward svc/frontend 8081:80`. Register and log in as in the auth runbook (this sets `$login` and `$pw`), then:

```powershell
$h = @{ Authorization = "Bearer $($login.token)" }
$json = 'application/json'
Invoke-RestMethod 'http://localhost:8081/api/cart/me/items' -Method Post -Headers $h -ContentType $json -Body '{"productId":1,"qty":1}'
Invoke-RestMethod 'http://localhost:8081/api/orders/me/checkout' -Method Post -Headers $h   # status CONFIRMED
Invoke-RestMethod 'http://localhost:8081/api/cart/me' -Headers $h                          # items empty
function Get-Code($Uri, $Method = 'Get', $Headers = @{}, $Body = $null) {
    try { (Invoke-WebRequest $Uri -Method $Method -Headers $Headers -ContentType $json -Body $Body -UseBasicParsing).StatusCode }
    catch { [int]$_.Exception.Response.StatusCode }
}
Get-Code 'http://localhost:8081/api/cart/me'                                    # 401
Get-Code 'http://localhost:8081/api/orders/me'                                  # 401
Get-Code 'http://localhost:8081/api/products/1/reserve' 'Post' @{} '{"qty":1}'  # 401
Get-Code 'http://localhost:8081/api/products/1/reserve' 'Post' $h '{"qty":1}'   # 403
Get-Code 'http://localhost:8081/api/cart/bob'                                   # 401 without a token, 404 with one
Get-Code 'http://localhost:8081/api/products'                                   # 200, no token
```

Pass: each line gives the status in its comment (AC-1, AC-3, AC-7, AC-11, AC-12). The smoke user and one order stay (orders are in memory). Read-only repeat: `k8s/probe.ps1` with `PROBE_TOKEN` from the environment.

Then check all three services' logs for the token, the password, or an `Authorization` value. The output must be empty:

```powershell
kubectl -n shopkube logs deploy/cart-service --since=10m | Select-String -SimpleMatch -Pattern $login.token, $pw, 'Bearer '
kubectl -n shopkube logs deploy/order-service --since=10m | Select-String -SimpleMatch -Pattern $login.token, $pw, 'Bearer '
kubectl -n shopkube logs deploy/product-service --since=10m | Select-String -SimpleMatch -Pattern $login.token, $pw, 'Bearer '
```

## Rotate a Secret

Delete it (`kubectl -n shopkube delete secret <name>`), create it again, then restart its readers. Running pods keep the old value until restarted.

| Changed | Restart | Effect |
| --- | --- | --- |
| `JWT_SECRET` | `kubectl -n shopkube rollout restart deploy/auth-service deploy/cart-service deploy/order-service deploy/product-service` | All tokens invalid. A service left on the old value answers 401. Recreating `auth-secrets` replaces all its keys: enter the admin values again |
| `RESERVE_SERVICE_TOKEN` | `kubectl -n shopkube rollout restart deploy/order-service deploy/product-service` | Restart both together or every checkout gives 502. Loses orders, resets stock |

## Recovery

No alert manager: check by hand. Logs are JSON with `event`, `outcome` and `requestId`; order forwards `requestId`, so one id follows a checkout. Logs never hold tokens, keys or raw usernames. Read them with `kubectl -n shopkube logs deploy/<name> --since=15m`.

Each request writes one route line with method, route pattern and status, never the path (the success metric, REL-3). Its `event` is `request` in cart-service and `route` in order and product: grep `"request"` for cart and `"route"` for the others.

| ID | Symptom (event) | Alert threshold |
| --- | --- | --- |
| R6 | Every checkout 502 (`service_credential_rejected`) | any |
| R7 | Checkout 401 (`token_rejected`) | over 3 in 5 min |
| R8 | Checkout 502 (`cart_unavailable`, `reservation_failed`) | over 3 in 5 min |
| R9 | Cart not cleared after an order (`cart_clear_failed`) | any |
| R10 | `auth_rejected` (cart, order, product); `reserve_denied` (product) | over 50 in 5 min; any |
| R11 | `startup_refused`; cart, order or product not ready | any; over 2 min |

### R6: credentials differ

The riskiest case: probes stay green.

```powershell
kubectl -n shopkube logs deploy/order-service --since=15m | Select-String service_credential_rejected
kubectl -n shopkube rollout restart deploy/order-service deploy/product-service
```

This loses orders and resets stock. If checkout still fails, recreate `service-credentials` (rotation) and restart both again.

### R7: tokens rejected

Usually `JWT_SECRET` differs between services, or the token expired (log in again).

```powershell
kubectl -n shopkube logs deploy/order-service --since=15m | Select-String token_rejected
```

Fix: restart auth, cart, order and product (rotation table).

### R8: downstream failure

The cart is kept; the shopper can retry. Find the failing call by `requestId`:

```powershell
kubectl -n shopkube get pod -l 'app in (cart-service,product-service,redis)'
kubectl -n shopkube logs deploy/cart-service --tail=100
kubectl -n shopkube logs deploy/product-service --tail=100
```

A reserve that timed out may have taken stock without an order (K1): stock comes back only when product-service restarts.

### R9: cart not cleared

The order stands. Ask the shopper to clear the cart and not to check out again (a second checkout orders twice).

```powershell
kubectl -n shopkube logs deploy/order-service --since=15m | Select-String cart_clear_failed
```

### R10: rejections

Find the source: an old client on removed routes, or a guessing script. A `reserve_denied` means a user token reached reserve: find who and why. If the service credential may have leaked, recreate `service-credentials` and do R6.

```powershell
kubectl -n shopkube logs deploy/cart-service --since=15m | Select-String auth_rejected
kubectl -n shopkube logs deploy/order-service --since=15m | Select-String auth_rejected
kubectl -n shopkube logs deploy/product-service --since=15m | Select-String 'auth_rejected|reserve_denied'
```

### R11: refused or not ready

```powershell
kubectl -n shopkube describe pod -l app=<cart-service|order-service|product-service>
kubectl -n shopkube logs deploy/<name> --tail=100
```

- `CreateContainerConfigError`: a Secret or key is missing. Create it, then `kubectl -n shopkube rollout restart deploy/<name>`.
- `startup_refused` names the setting (`JWT_SECRET` or `RESERVE_SERVICE_TOKEN`): fix the Secret to its rule, then restart.
- Old pods keep serving while new ones cannot start, and the old open routes stay open until they stop: do not leave a half rollout.

## Rollback

Triggers: a forged or token-less call succeeds; a secret or token in logs; checkout 502 for 15 min after R6-R8; pods not Ready 15 min after fixing a Secret.

`git revert` REQ-002 (and REQ-003 if merged), then `deploy.ps1`. Do not use `rollout undo`: image tag `1.0` is rebuilt. Carts deleted by the purge are not restored, and reserve is open again.
