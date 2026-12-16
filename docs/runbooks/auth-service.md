# Runbook: shop secrets, rollout and recovery (REQ-001 OPS-9, REQ-002 OPS-11)

<!-- Format: short. Keep this document under 2,500 words. -->

For the repo owner on minikube, namespace `shopkube`. Commands are PowerShell, run from the repo root. Updated 2026-12-16 for REQ-001 and REQ-002 (cart, order and product need tokens). Settings: `.env.example` in each of the four services.

Never put a real value in git, chat, logs or a ticket.

## Secrets

| Secret | Key | Required | Read by | Rule |
| --- | --- | --- | --- | --- |
| `redis-auth` | `REDIS_PASSWORD` | yes | redis, auth-service, cart-service | Random hex or URL-safe base64. A `"` or `\` stops Redis from starting |
| `auth-secrets` | `JWT_SECRET` | yes | auth-service, cart-service, order-service, product-service | Random, at least 32 bytes, not a placeholder. One value for all four |
| `service-credentials` | `RESERVE_SERVICE_TOKEN` | yes | order-service, product-service only | Random, at least 32 bytes, visible ASCII (hex is fine), not a placeholder, different from `JWT_SECRET`. No other Deployment may read it (`k8s/check-manifest.ps1`) |
| `auth-secrets` | `ADMIN_USERNAME` | no | auth-service | 3-32 characters: letters, digits, `.` `_` `-` |
| `auth-secrets` | `ADMIN_PASSWORD` | no | auth-service | 8-72 characters and at most 72 UTF-8 bytes, with a letter and a digit |

Set both `ADMIN_*` keys or neither. With one or none, no admin is created and one warning is logged. An invalid value stops startup.

## Create the Secrets (before the first deploy)

Values stay out of arguments, history and files. Use `create`, not `apply`: `apply` copies values into an annotation that `describe` prints.

`create` fails if a Secret exists, so check first (to replace one, see rotation).

```powershell
kubectl create namespace shopkube   # skip if it exists
kubectl -n shopkube get secret
```

Run this function block first, in the same session as the create commands:

```powershell
function New-RandomHex([int]$Bytes) {
    $b = New-Object byte[] $Bytes
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b)
    -join ($b | ForEach-Object { $_.ToString('x2') })
}

function New-ShopSecret([string]$Name, [hashtable]$Values) {
    $data = @{}
    foreach ($key in $Values.Keys) {
        $data[$key] = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($Values[$key]))
    }
    @{ apiVersion = 'v1'; kind = 'Secret'; type = 'Opaque'
       metadata = @{ name = $Name; namespace = 'shopkube' }
       data = $data } | ConvertTo-Json | kubectl create -f -
}
```

`redis-auth`:

```powershell
New-ShopSecret redis-auth @{ REDIS_PASSWORD = New-RandomHex 32 }
```

`auth-secrets` with an admin (type the password only at the prompt):

```powershell
$admin = (Get-Credential -Message 'ShopKube admin').GetNetworkCredential()
New-ShopSecret auth-secrets @{
    JWT_SECRET     = New-RandomHex 48
    ADMIN_USERNAME = $admin.UserName
    ADMIN_PASSWORD = $admin.Password
}
Remove-Variable admin
```

Without an admin:

```powershell
New-ShopSecret auth-secrets @{ JWT_SECRET = New-RandomHex 48 }
```

`service-credentials` (the new Secret for REQ-002):

```powershell
New-ShopSecret service-credentials @{ RESERVE_SERVICE_TOKEN = New-RandomHex 48 }
```

Check names and keys without printing values:

```powershell
kubectl -n shopkube describe secret redis-auth auth-secrets service-credentials
```

## Local run (`.env.example`)

The apps do not read `.env` files. Export the variables in your session instead. `.gitignore` ignores `.env` and `.env.*` (not `.env.example`), so a local `.env` stays out of git. Settings and defaults: `<service>/.env.example`.

```powershell
$b = New-Object byte[] 48; [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b)
$env:JWT_SECRET = -join ($b | ForEach-Object { $_.ToString('x2') })   # the same in all four services
$b = New-Object byte[] 48; [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b)
$env:RESERVE_SERVICE_TOKEN = -join ($b | ForEach-Object { $_.ToString('x2') })   # order and product only
$env:REDIS_HOST = 'localhost'
```

Start each service from a session that has the variables it needs (README, "Run locally"). Cart, order and product refuse to start without `JWT_SECRET`; order and product also need `RESERVE_SERVICE_TOKEN`. Messages name the setting, never the value. `BCRYPT_COST` (auth) must be 10-12. An empty `REDIS_PASSWORD` is for a local Redis with no password. Start Redis with `docker run -d -p 6379:6379 redis:7-alpine`; auth-service steps: `auth-service/README.md`.

## Rollout

1. Create the three Secrets (`service-credentials` is the new one).
2. Deploy: `powershell -ExecutionPolicy Bypass -File deploy.ps1`. It stops before building if a required Secret or key is missing (REL-1). Expect brief checkout failures; old open routes serve until the old pods stop.
3. Once, after the pods are Ready, delete the old carts (SEC-11). They were saved under typed names, so a user who registers that name would see them. This is irreversible and is not part of `deploy.ps1`. It touches only `cart:*` keys, not `auth:user:*`:

```powershell
kubectl -n shopkube exec deploy/redis -- redis-cli eval "local k=redis.call('keys','cart:*') for _,v in ipairs(k) do redis.call('del',v) end return #k" 0
```

The result is the number of carts deleted. The Redis container already holds the password (`REDISCLI_AUTH`), so none is typed.

4. Orders and stock are in memory: a restart of order-service loses orders and a restart of product-service resets stock.
5. Smoke test. In a second window: `kubectl -n shopkube port-forward svc/frontend 8081:80`. First the auth check:

```powershell
$api = 'http://localhost:8081/api/auth'
$user = "smoke$(Get-Random -Maximum 99999)"
$pw = "Aa1$([guid]::NewGuid().ToString('N'))"
$body = @{ username = $user; password = $pw } | ConvertTo-Json
Invoke-RestMethod "$api/register" -Method Post -ContentType 'application/json' -Body $body
$login = Invoke-RestMethod "$api/login" -Method Post -ContentType 'application/json' -Body $body
Invoke-RestMethod "$api/me" -Headers @{ Authorization = "Bearer $($login.token)" }
kubectl -n shopkube logs deploy/auth-service --since=10m | Select-String -SimpleMatch -Pattern $pw, $login.token, '$2a$', '$2b$'
```

Pass: register and login succeed, `me` shows `roles` containing `CUSTOMER`, and the last command (password, token or hash in logs) prints nothing.

The smoke user stays in Redis. To delete it: `kubectl -n shopkube exec deploy/redis -- redis-cli del "auth:user:$user"`.

Then the shop check, in the same session (it adds one item and one in-memory order; the token is never printed):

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
Get-Code 'http://localhost:8081/api/cart/me'                                              # 401
Get-Code 'http://localhost:8081/api/orders/me'                                            # 401
Get-Code 'http://localhost:8081/api/products/1/reserve' 'Post' @{} '{"qty":1}'            # 401
Get-Code 'http://localhost:8081/api/products/1/reserve' 'Post' $h '{"qty":1}'             # 403
Get-Code 'http://localhost:8081/api/cart/bob'                                             # 401 or 404, never bob's data
Get-Code 'http://localhost:8081/api/products'                                             # 200, no token
```

Pass: each line gives the status in its comment (AC-1, AC-3, AC-7, AC-11, AC-12). For a read-only repeat, use `k8s/probe.ps1` (`PROBE_TOKEN` from the environment). Then check the logs of cart, order and product for a token, key, `Authorization` value or raw username: the output must be empty.

```powershell
kubectl -n shopkube logs deploy/order-service --since=10m | Select-String -SimpleMatch -Pattern $login.token, $pw
```

## Change or rotate a Secret

Delete the Secret, create it again (above), then restart its readers. Running pods keep the old value until restarted.

| Changed | Restart | Effect |
| --- | --- | --- |
| `JWT_SECRET` | `kubectl -n shopkube rollout restart deploy/auth-service deploy/cart-service deploy/order-service deploy/product-service` | All tokens become invalid; `usernameHash` in logs changes. A service left on the old value answers 401 |
| `RESERVE_SERVICE_TOKEN` | `kubectl -n shopkube rollout restart deploy/order-service deploy/product-service` | Restart both together, or every checkout gives 502. Loses orders, resets stock |
| `REDIS_PASSWORD` | `kubectl -n shopkube rollout restart deploy/redis deploy/auth-service deploy/cart-service` | Short outage; data stays |
| `ADMIN_*` | `kubectl -n shopkube rollout restart deploy/auth-service` | An existing user is never overwritten, so a new `ADMIN_PASSWORD` has no effect until you delete the user (below) |

Delete with `kubectl -n shopkube delete secret <name>`. Recreating `auth-secrets` replaces all its keys, so enter the admin values again.

For a new admin password, delete the user (check the name), then restart auth-service:

```powershell
kubectl -n shopkube exec deploy/redis -- redis-cli del auth:user:<admin-username-in-lower-case>
```

## Recovery

No alert manager: check by hand.

| ID | Symptom | Alert threshold |
| --- | --- | --- |
| R1 | auth-service not ready | over 2 min |
| R2 | 503 on register or login, `store_error` | over 5 in 5 min |
| R3 | Many login failures | over 50% for 10 min |
| R4 | `startup_refused` | any |
| R5 | Redis memory high | `used_memory` over 80% of `maxmemory` 64mb (about 51M) |
| R6 | Order and product hold different service credentials: every checkout 502 (`service_credential_rejected`) | any |
| R7 | Checkout 401 (`token_rejected`), or `auth_rejected` `bad_token` for valid users | over 3 in 5 min |
| R8 | Checkout 502 (`cart_unavailable`, `reservation_failed`) | over 3 in 5 min |
| R9 | Cart not cleared after an order (`cart_clear_failed`) | any |
| R10 | Many `auth_rejected`, or any `reserve_denied` | over 50 in 5 min; any |
| R11 | `startup_refused` or cart, order, product not ready | any; over 2 min |

### R1: auth-service not ready

```powershell
kubectl -n shopkube get pod -l app=auth-service
kubectl -n shopkube describe pod -l app=auth-service
kubectl -n shopkube logs deploy/auth-service --tail=100
```

- `CreateContainerConfigError`: a Secret or required key is missing. Create it, then `kubectl -n shopkube rollout restart deploy/auth-service`. A missing `redis-auth` also stops redis and cart-service: restart all three.
- `CrashLoopBackOff`: read the log. For a refused start, see R4.
- `ImagePullBackOff`: the image is not in minikube. Run `deploy.ps1` again.

### R2: 503 on register or login

`/auth/me` keeps working because it does not use Redis.

```powershell
kubectl -n shopkube get pod -l app=redis
kubectl -n shopkube logs deploy/redis --tail=100
kubectl -n shopkube get pvc redis-data
kubectl -n shopkube exec deploy/redis -- redis-cli ping
```

- PVC not `Bound`: `kubectl -n shopkube describe pvc redis-data`.
- `NOAUTH` in an app log (no password was sent): check that its Deployment reads `REDIS_PASSWORD` from `redis-auth`.
- `WRONGPASS` (wrong password): pods hold different values. Restart redis, auth-service and cart-service together (see rotation).
- `OOM command not allowed`: see R5.

### R3: password guessing

nginx limits login and register to 5 requests per second per client IP per nginx replica, burst 10, then returns 429. There is no lockout.

```powershell
kubectl -n shopkube logs deploy/auth-service --since=15m | Select-String 'login'
```

- Group failures by `usernameHash`.
- For distributed guessing, block it at the network, or stop auth: `kubectl -n shopkube scale deploy/auth-service --replicas=0`. Login, register and `me` then fail.
- Restore: `kubectl -n shopkube scale deploy/auth-service --replicas=1`. A deploy also restores it.

### R4: startup refused

Key and TTL refusals write `startup_refused`. BCrypt cost and admin errors do not: read the exception message in the log.

| Log message | Fix |
| --- | --- |
| `JWT_SECRET must be set and at least 32 bytes` | Recreate `auth-secrets` |
| `JWT_SECRET must not be a placeholder value` | Recreate `auth-secrets` with a random value |
| `JWT_TTL_SECONDS must be greater than zero` | Set a positive value in `k8s/shopkube.yaml` (default 3600), then `kubectl apply -f k8s/shopkube.yaml` |
| `BCRYPT_COST must be between 10 and 12` | Set 10-12 in `k8s/shopkube.yaml`, then `kubectl apply -f k8s/shopkube.yaml` |
| Error about the admin username or password | Recreate `auth-secrets` to the rules above |

Then `kubectl -n shopkube rollout restart deploy/auth-service`.

Not a refused start:
- WARN `admin_seed` `conflict` means a non-admin has the admin name. Delete that user (see rotation) and restart.
- Registering the `ADMIN_USERNAME` gives 409 even before the admin is seeded (SEC-3). This is intended.

### R5: Redis memory

```powershell
kubectl -n shopkube exec deploy/redis -- redis-cli info memory | Select-String '^(used_memory|used_memory_human|maxmemory_human):'
```

Act when `used_memory` is over 53687091 bytes (`51.20M`). At 64mb, writes fail (`noeviction`): registration and carts. This replaces operations.md's "80% of 128 Mi", which Redis never reaches.

To raise the cap, edit `--maxmemory` in `k8s/shopkube.yaml` (keep the 128 Mi container limit well above it), then `kubectl apply -f k8s/shopkube.yaml`.

### Cart, order and product (REQ-002)

Logs are JSON with `event`, `outcome` and `requestId`; order forwards `requestId` to cart and product, so one id follows a checkout. Read them with `kubectl -n shopkube logs deploy/<name> --since=15m`. Logs never hold tokens, keys or raw usernames.

**R6: credentials differ.** The riskiest case: probes stay green.

```powershell
kubectl -n shopkube rollout restart deploy/order-service deploy/product-service
```

This loses orders and resets stock. If checkout still fails, recreate `service-credentials` (rotation above) and restart both again.

**R7: tokens rejected.** Usually `JWT_SECRET` differs between services, or the token expired (log in again). After changing `JWT_SECRET`, restart auth, cart, order and product (rotation table).

**R8: downstream failure.** The cart is kept; the shopper can retry. Check by `requestId`:

```powershell
kubectl -n shopkube get pod -l 'app in (cart-service,product-service,redis)'
kubectl -n shopkube logs deploy/cart-service --tail=100
kubectl -n shopkube logs deploy/product-service --tail=100
```

A reserve that timed out may have taken stock without an order (K1): stock comes back only when product-service restarts.

**R9: cart not cleared.** The order stands. Ask the shopper to clear the cart and not to check out again (a second checkout orders twice).

**R10: rejections.** Find the source: an old client on removed routes, or a guessing script. A `reserve_denied` means a user token reached reserve: find who and why. If the service credential may have leaked, recreate `service-credentials` and do R6.

**R11: refused or not ready.** `kubectl -n shopkube describe pod -l app=<name>` and the log. `CreateContainerConfigError` means a Secret or key is missing: create it, then `kubectl -n shopkube rollout restart deploy/<name>`. `startup_refused` names the setting (`JWT_SECRET` or `RESERVE_SERVICE_TOKEN`): fix the Secret to its rule above, then restart. Old pods keep serving while new ones cannot start, and until they stop the old open routes stay open: do not leave a half rollout.

## Backup

There are no automatic backups. `minikube delete` destroys the data.

```powershell
kubectl -n shopkube exec deploy/redis -- redis-cli --scan --pattern 'auth:user:*'
$pod = kubectl -n shopkube get pod -l app=redis -o name
Push-Location $HOME   # outside the repo
kubectl cp "shopkube/$($pod -replace '^pod/',''):/data/appendonlydir" ./redis-backup
Pop-Location
```

`$HOME\redis-backup` holds password hashes: keep it out of the repo. When done: `Remove-Item -Recurse -Force "$HOME\redis-backup"`. Restore is untested.

## Rollback

Trigger: smoke test fails for 15 min; over 5 `/api/auth` 5xx in 5 min for 10 min; a password, hash or token in logs; or cart or order tests fail.

- **Auth only:** `kubectl -n shopkube scale deploy/auth-service --replicas=0`. Keep the Service: nginx cannot start if `auth-service` does not resolve.
- **REQ-002 (token checks):** `git revert` the REQ-002 merge, and REQ-003 if it has merged, then run `deploy.ps1`. Carts deleted by the purge are not restored, and reserve is open again. Triggers: a forged or token-less call succeeds; a secret or token in logs; checkout 502 for 15 min after R6-R8; pods not Ready 15 min after fixing a Secret.
- **Whole release:** `git revert` the merge and run `deploy.ps1`. Do not use `rollout undo`, because image tag `1.0` is rebuilt. Then delete what `apply` leaves behind: `kubectl -n shopkube delete deploy/auth-service svc/auth-service networkpolicy/redis-allow-auth-cart`.
- Do not revert the cart-service Redis password while Redis still requires one.
- Data: keep PVC `redis-data`. `auth:user:*` keys can stay.
