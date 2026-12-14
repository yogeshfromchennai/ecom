# auth-service

Register, log in and issue JWTs for ShopKube (REQ-001). Spring Boot 3.3.13, Java 21, Redis. Port 8080; nginx exposes it at `/api/auth`.

- API: `docs/api/openapi.yaml` (differences from design: `docs/api/README.md`).
- Settings: `auth-service/.env.example` (defaults and which are secret).
- Operations: `docs/runbooks/auth-service.md`.

## Run locally
Needs Redis without a password on localhost:

```powershell
docker run -d --name shop-redis -p 6379:6379 redis:7-alpine
```

Set the signing key for this PowerShell session only (never commit it):

```powershell
$bytes = New-Object byte[] 48
[System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
$env:JWT_SECRET = -join ($bytes | ForEach-Object { $_.ToString('x2') })
```

Optional admin, set both or neither:

```powershell
$admin = (Get-Credential -Message 'Local admin').GetNetworkCredential()
$env:ADMIN_USERNAME = $admin.UserName
$env:ADMIN_PASSWORD = $admin.Password
```

Start the service from the repo root:

```powershell
.\mvnw.cmd -f auth-service/pom.xml spring-boot:run
```

Check it:

```powershell
Invoke-RestMethod http://localhost:8080/actuator/health/readiness
Invoke-RestMethod http://localhost:8080/auth/register -Method Post -ContentType 'application/json' -Body '{"username":"alice","password":"Passw0rdX"}'
```

Startup stops with a clear message if `JWT_SECRET` is missing, shorter than 32 bytes or a placeholder. The message never prints the key.

## Test and build
```powershell
.\mvnw.cmd -B -ntp -q -f auth-service/pom.xml test
.\mvnw.cmd -B -ntp -q -f auth-service/pom.xml -DskipTests package
```

The Redis integration test uses Testcontainers, so Docker must be running. The Docker image is built by `deploy.ps1` (`auth-service/Dockerfile`, non-root user 10001).

## Layout
`web/` HTTP and security, `user/` registration, login, seed and Redis store, `token/` JWT key and encoder, `audit/` log events and counters. Design: `docs/design/REQ-001/`.
