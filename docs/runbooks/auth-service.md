# Runbook: auth-service secrets, rollout and recovery (REQ-001, OPS-9)

<!-- Format: short. Keep this document under 1,500 words. -->

For the repo owner on minikube, namespace `shopkube`. Commands are PowerShell, run from the repo root. Updated 2026-12-14 for the built release (REQ-001). Settings: `auth-service/.env.example`.

Never put a real value in git, chat, logs or a ticket. Cart, order and product tokens (REQ-002): `docs/runbooks/cart-order-jwt.md`.

## Secrets

| Secret | Key | Required | Read by | Rule |
| --- | --- | --- | --- | --- |
| `redis-auth` | `REDIS_PASSWORD` | yes | redis, auth-service, cart-service | Random hex or URL-safe base64. A `"` or `\` stops Redis from starting |
| `auth-secrets` | `JWT_SECRET` | yes | auth, cart, order, product | Random, at least 32 bytes, not a placeholder |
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

Check names and keys without printing values:

```powershell
kubectl -n shopkube describe secret redis-auth auth-secrets
```

## Local run (`.env.example`)

The app does not read `auth-service/.env`. Export the variables in your session instead. `.gitignore` ignores `.env` and `.env.*` (not `.env.example`), so a local `.env` stays out of git. Settings and defaults: `auth-service/.env.example`.

```powershell
$b = New-Object byte[] 48; [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b)
$env:JWT_SECRET = -join ($b | ForEach-Object { $_.ToString('x2') })
$env:REDIS_HOST = 'localhost'
```

`BCRYPT_COST` must be 10-12. An empty `REDIS_PASSWORD` is for a local Redis with no password. Start Redis with `docker run -d -p 6379:6379 redis:7-alpine`, then run the service as in `auth-service/README.md`.

## Rollout

1. Create the Secrets: `redis-auth`, `auth-secrets`, and `service-credentials` since REQ-002 (`docs/runbooks/cart-order-jwt.md`, "Secrets").
2. Deploy: `powershell -ExecutionPolicy Bypass -File deploy.ps1`. It stops before building if a required Secret or key is missing (REL-1).
3. Expect one short Redis outage. On the first rollout, existing carts are lost once.
4. Smoke test. In a second window: `kubectl -n shopkube port-forward svc/frontend 8081:80`. Then:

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

## Change or rotate a Secret

Delete the Secret, create it again (above), then restart its readers. Running pods keep the old value until restarted.

| Changed | Restart | Effect |
| --- | --- | --- |
| `JWT_SECRET` | `kubectl -n shopkube rollout restart deploy/auth-service deploy/cart-service deploy/order-service deploy/product-service` | All tokens become invalid; `usernameHash` in logs changes. Cart, order and product read it too |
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

### R1: auth-service not ready

```powershell
kubectl -n shopkube get pod -l app=auth-service
kubectl -n shopkube describe pod -l app=auth-service
kubectl -n shopkube logs deploy/auth-service --tail=100
```

- `CreateContainerConfigError`: a Secret or required key is missing. Create it, then `kubectl -n shopkube rollout restart deploy/redis deploy/auth-service deploy/cart-service deploy/order-service deploy/product-service`. A missing `auth-secrets` stops auth, cart, order and product; a missing `service-credentials` stops order-service and product-service. A missing `redis-auth` stops redis, auth-service and cart-service. Restart every Deployment that reads the Secret you created.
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
- **Whole release:** `git revert` the merge and run `deploy.ps1`. Do not use `rollout undo`, because image tag `1.0` is rebuilt. Then delete what `apply` leaves behind: `kubectl -n shopkube delete deploy/auth-service svc/auth-service networkpolicy/redis-allow-auth-cart`.
- Do not revert the cart-service Redis password while Redis still requires one.
- Data: keep PVC `redis-data`. `auth:user:*` keys can stay.
