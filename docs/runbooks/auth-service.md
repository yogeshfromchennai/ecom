# Runbook: auth-service secrets, rollout and recovery (REQ-001, OPS-9)

<!-- Format: short. Keep this document under 1,500 words. -->

For the repo owner on minikube, namespace `shopkube`. Commands are PowerShell, run from the repo root. Dated 2026-12-13.

Never put a real value in git, chat, logs or a ticket.

## Secrets

| Secret | Key | Required | Read by | Rule |
| --- | --- | --- | --- | --- |
| `redis-auth` | `REDIS_PASSWORD` | yes | redis, auth-service, cart-service | Random hex or URL-safe base64. A `"` or `\` stops Redis from starting |
| `auth-secrets` | `JWT_SECRET` | yes | auth-service | Random, at least 32 bytes, not a placeholder |
| `auth-secrets` | `ADMIN_USERNAME` | no | auth-service | 3-32 characters: letters, digits, `.` `_` `-` |
| `auth-secrets` | `ADMIN_PASSWORD` | no | auth-service | 8-72 characters, a letter and a digit; no `"` (PowerShell alters it) |

Set both `ADMIN_*` keys or neither. With one or none, no admin is created and one warning is logged. An invalid value stops startup.

## Create the Secrets (before the first deploy)

```powershell
kubectl create namespace shopkube   # skip if it exists

function New-RandomHex([int]$Bytes) {
    $b = New-Object byte[] $Bytes
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b)
    -join ($b | ForEach-Object { $_.ToString('x2') })
}
```

`redis-auth`:

```powershell
kubectl -n shopkube create secret generic redis-auth "--from-literal=REDIS_PASSWORD=$(New-RandomHex 32)"
```

`auth-secrets` with an admin (the prompt keeps the password out of shell history):

```powershell
$admin = (Get-Credential -Message 'ShopKube admin').GetNetworkCredential()
kubectl -n shopkube create secret generic auth-secrets "--from-literal=JWT_SECRET=$(New-RandomHex 48)" "--from-literal=ADMIN_USERNAME=$($admin.UserName)" "--from-literal=ADMIN_PASSWORD=$($admin.Password)"
Remove-Variable admin
```

Without an admin:

```powershell
kubectl -n shopkube create secret generic auth-secrets "--from-literal=JWT_SECRET=$(New-RandomHex 48)"
```

The values are briefly visible in the local `kubectl` process arguments. Run this on a machine only you use.

Check names and keys without printing values:

```powershell
kubectl -n shopkube describe secret redis-auth auth-secrets
```

## Local run (`.env.example`)

`auth-service/.env.example` lists these entries. Keep real values in your environment or an untracked file.

```
JWT_SECRET=<generate-48-random-bytes>
ADMIN_USERNAME=
ADMIN_PASSWORD=
REDIS_HOST=localhost
REDIS_PASSWORD=
REDIS_TIMEOUT_MS=2000
JWT_TTL_SECONDS=3600
BCRYPT_COST=10
```

`BCRYPT_COST` must be 10-12. An empty `REDIS_PASSWORD` is for a local Redis with no password.

## Rollout

1. Create both Secrets.
2. Deploy: `powershell -ExecutionPolicy Bypass -File deploy.ps1`. It stops before building if a required Secret or key is missing (REL-1).
3. Expect one short Redis outage. On the first rollout, existing carts are lost once.
4. Smoke test. In a second window: `kubectl -n shopkube port-forward svc/frontend 8081:80`. Then:

```powershell
$api = 'http://localhost:8081/api/auth'
$body = @{ username = "smoke$(Get-Random -Maximum 99999)"; password = "Aa1$([guid]::NewGuid().ToString('N'))" } | ConvertTo-Json
Invoke-RestMethod "$api/register" -Method Post -ContentType 'application/json' -Body $body
$login = Invoke-RestMethod "$api/login" -Method Post -ContentType 'application/json' -Body $body
Invoke-RestMethod "$api/me" -Headers @{ Authorization = "Bearer $($login.token)" }
```

Pass: register and login succeed, `me` shows role `CUSTOMER`, and no password, hash or token appears in `kubectl -n shopkube logs deploy/auth-service`.

## Change or rotate a Secret

Delete the Secret, create it again (above), then restart its readers. Running pods keep the old value until restarted.

| Changed | Restart | Effect |
| --- | --- | --- |
| `JWT_SECRET` | `kubectl -n shopkube rollout restart deploy/auth-service` | All tokens become invalid; `usernameHash` in logs changes |
| `REDIS_PASSWORD` | `kubectl -n shopkube rollout restart deploy/redis deploy/auth-service deploy/cart-service` | Short outage; data stays |
| `ADMIN_*` | `kubectl -n shopkube rollout restart deploy/auth-service` | An existing user is never overwritten |

Delete with `kubectl -n shopkube delete secret <name>`. Recreating `auth-secrets` replaces all its keys, so enter the admin values again.

To change the admin password, delete the stored user first, then restart auth-service. Check the name, because this removes the account:

```powershell
kubectl -n shopkube exec deploy/redis -- redis-cli del auth:user:<admin-username-in-lower-case>
```

## Recovery

Alerts are checked by hand. There is no alert manager.

| ID | Symptom | Alert threshold |
| --- | --- | --- |
| R1 | auth-service not ready | over 2 min |
| R2 | 503 on register or login, `store_error` | over 5 in 5 min |
| R3 | Many login failures | over 50% for 10 min |
| R4 | `startup_refused` | any |
| R5 | Redis memory high | over 80% of 128 Mi |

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
- `NOAUTH` or `WRONGPASS`: pods hold different passwords. Restart redis, auth-service and cart-service together (see rotation).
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

| Log message | Fix |
| --- | --- |
| `JWT_SECRET must be set and at least 32 bytes` | Recreate `auth-secrets` |
| `JWT_SECRET must not be a placeholder value` | Recreate `auth-secrets` with a random value |
| Error about `BCRYPT_COST` | Set 10-12 in `k8s/shopkube.yaml`, then `kubectl apply -f k8s/shopkube.yaml` |
| Error about the admin username or password | Recreate `auth-secrets` to the rules above |

Then `kubectl -n shopkube rollout restart deploy/auth-service`. If the log shows `admin_seed` with outcome `conflict`, a non-admin user already has the admin name. Delete that user (see rotation) and restart.

### R5: Redis memory

```powershell
kubectl -n shopkube exec deploy/redis -- redis-cli info memory
```

Redis refuses writes at `maxmemory` 64 MB (`noeviction`), which affects registration and carts. This is below the 128 Mi alert, so compare `used_memory` with `maxmemory`. To raise it, edit `--maxmemory` (and, if needed, the memory limit, keeping it well above) in `k8s/shopkube.yaml`, then `kubectl apply -f k8s/shopkube.yaml`.

## Backup

There are no automatic backups. `minikube delete` destroys the data.

```powershell
kubectl -n shopkube exec deploy/redis -- redis-cli --scan --pattern 'auth:user:*'
$pod = kubectl -n shopkube get pod -l app=redis -o name
kubectl cp "shopkube/$($pod -replace '^pod/',''):/data/appendonlydir" ./redis-backup
```

The copy holds password hashes. Keep it out of the repo and delete it when done. A restore has not been designed or tested.

## Rollback

Trigger: smoke test fails for 15 min; over 5 `/api/auth` 5xx in 5 min for 10 min; a password, hash or token in logs; or cart or order tests fail.

- **Auth only:** `kubectl -n shopkube scale deploy/auth-service --replicas=0`. Keep the Service: nginx cannot start if `auth-service` does not resolve.
- **Whole release:** `git revert` the merge and run `deploy.ps1`. Do not use `rollout undo`, because image tag `1.0` is rebuilt. Then delete what `apply` leaves behind: `kubectl -n shopkube delete deploy/auth-service svc/auth-service networkpolicy/redis-allow-auth-cart`.
- Do not revert the cart-service Redis password while Redis still requires one.
- Data: keep PVC `redis-data`. `auth:user:*` keys can stay.
