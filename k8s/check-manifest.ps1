# REQ-001 manifest check: OPS-2, REL-4, REL-8, SEC-7 (dependency-free; no cluster needed).
# Usage: powershell -ExecutionPolicy Bypass -File k8s/check-manifest.ps1 [-Path k8s/shopkube.yaml]
param([string]$Path = (Join-Path $PSScriptRoot 'shopkube.yaml'))

$ErrorActionPreference = 'Stop'
$text = Get-Content -Raw -LiteralPath $Path
$docs = [regex]::Split($text, '(?m)^---\s*$')
$failures = New-Object System.Collections.Generic.List[string]

function Check([bool]$ok, [string]$name) {
    if ($ok) { Write-Host "PASS  $name" } else { Write-Host "FAIL  $name"; $failures.Add($name) }
}

# Find a document by kind and metadata name (flow or block style).
function Get-Doc([string]$kind, [string]$name) {
    foreach ($d in $docs) {
        if ($d -match "(?m)^kind:\s*$kind\s*$" -and $d -match "(?m)name:\s*$([regex]::Escape($name))\b") { return $d }
    }
    return ''
}

$redis   = Get-Doc 'Deployment' 'redis'
$pvc     = Get-Doc 'PersistentVolumeClaim' 'redis-data'
$netpol  = Get-Doc 'NetworkPolicy' 'redis-allow-auth-cart'
$auth    = Get-Doc 'Deployment' 'auth-service'
$authSvc = Get-Doc 'Service' 'auth-service'
$cart    = Get-Doc 'Deployment' 'cart-service'
$secretRef = 'name:\s*REDIS_PASSWORD\s*\r?\n\s*valueFrom:\s*\{\s*secretKeyRef:\s*\{\s*name:\s*redis-auth,\s*key:\s*REDIS_PASSWORD'

# OPS-2: auth-service Deployment and Service exist, JWT_SECRET from a Secret, probes, non-root
Check ($auth -ne '' -and $authSvc -ne '') 'OPS-2 auth-service Deployment and Service present'
Check ($auth -match 'name:\s*JWT_SECRET\s*\r?\n\s*valueFrom:\s*\{\s*secretKeyRef:\s*\{\s*name:\s*auth-secrets,\s*key:\s*JWT_SECRET') 'OPS-2 auth-service JWT_SECRET via secretKeyRef'
Check ($auth -match 'readinessProbe' -and $auth -match 'livenessProbe') 'OPS-2 auth-service has readiness and liveness probes'
Check ($auth -match 'runAsNonRoot:\s*true') 'SEC-11 auth-service runs as non-root'

# No literal secret values anywhere (env entries named *PASSWORD/SECRET/TOKEN/KEY must not carry value:)
$literal = [regex]::Matches($text, '(?im)name:\s*"?\w*(PASSWORD|SECRET|TOKEN|KEY)\w*"?\s*(,\s*value:|\r?\n\s*value:)')
Check ($literal.Count -eq 0) 'SEC-7 no literal secret values in env'
Check ($text -notmatch '(?im)^\s*kind:\s*Secret\s*$') 'SEC-7 manifest defines no Secret objects'

# REL-8: Redis durability
Check ($redis -match 'strategy:\s*\{\s*type:\s*Recreate') 'REL-8 Redis strategy Recreate'
Check ($pvc -match 'ReadWriteOnce' -and $pvc -match 'storage:\s*1Gi') 'REL-8 Redis PVC 1Gi RWO'
Check ($redis -match 'claimName:\s*redis-data' -and $redis -match 'mountPath:\s*/data') 'REL-8 PVC mounted at /data'
Check ($redis -match '--appendonly yes' -and $redis -match '--appendfsync everysec') 'REL-8 AOF enabled, everysec'
Check ($redis -match '--maxmemory \d+mb' -and $redis -match '--maxmemory-policy noeviction') 'SEC-9 Redis maxmemory with noeviction'

# SEC-7: password handling
Check ($text -notmatch '--requirepass') 'SEC-7 password not in redis-server argv (no --requirepass)'
Check ($redis -match '--include /run/redis-auth/redis-auth\.conf' -and $redis -match 'unset REDIS_PASSWORD') 'SEC-7 password via config file, unset before exec'
Check ($redis -match $secretRef) 'SEC-7 redis REDIS_PASSWORD via secretKeyRef'
Check ($auth -match $secretRef) 'SEC-7 auth-service REDIS_PASSWORD via secretKeyRef'
Check ($cart -match $secretRef) 'SEC-7 cart-service REDIS_PASSWORD via secretKeyRef'
$policyOk = $netpol -match 'policyTypes:\s*\[Ingress\]' -and $netpol -match 'app:\s*redis' -and
    $netpol -match 'app:\s*auth-service' -and $netpol -match 'app:\s*cart-service' -and
    $netpol -match 'port:\s*6379' -and ([regex]::Matches($netpol, 'podSelector').Count -eq 3)
Check $policyOk 'SEC-7 NetworkPolicy: Redis ingress only from auth-service and cart-service on 6379'

# REQ-004: cart-service and order-service verify tokens with the same signing key, from the Secret
$order  = Get-Doc 'Deployment' 'order-service'
$jwtRef = 'name:\s*JWT_SECRET\s*\r?\n\s*valueFrom:\s*\{\s*secretKeyRef:\s*\{\s*name:\s*auth-secrets,\s*key:\s*JWT_SECRET\s*\}'
Check ($cart -match $jwtRef) 'REQ-004 cart-service JWT_SECRET via secretKeyRef'
Check ($order -match $jwtRef) 'REQ-004 order-service JWT_SECRET via secretKeyRef'

# REQ-002 OPS-3, OPS-4, SEC-8, SEC-10 (AC-16 startup refusal is code, verified by the service tests): product-service verifies tokens too; the reserve credential
# comes from Secret service-credentials and only order-service and product-service may hold it.
$product = Get-Doc 'Deployment' 'product-service'
$tokRef  = 'name:\s*RESERVE_SERVICE_TOKEN\s*\r?\n\s*valueFrom:\s*\{\s*secretKeyRef:\s*\{\s*name:\s*service-credentials,\s*key:\s*RESERVE_SERVICE_TOKEN\s*\}'
Check ($product -match $jwtRef) 'OPS-3 product-service JWT_SECRET via secretKeyRef'
Check ($product -match $tokRef) 'OPS-3 product-service RESERVE_SERVICE_TOKEN via secretKeyRef'
Check ($order -match $tokRef) 'OPS-3 order-service RESERVE_SERVICE_TOKEN via secretKeyRef'
function Get-Holders([string]$needle) {
    @($docs | Where-Object { $_ -match '(?m)^kind:\s*(Deployment|StatefulSet|DaemonSet|Job|CronJob|Pod)\s*$' -and $_ -match $needle } |
        ForEach-Object { if ($_ -match 'name:\s*([\w-]+),\s*namespace') { $Matches[1] } else { '?' } } | Sort-Object)
}
$holders = Get-Holders 'service-credentials'
Check (($holders -join ',') -eq 'order-service,product-service') "OPS-4 service-credentials only in order-service and product-service (found: $($holders -join ','))"
$jwtHolders = Get-Holders 'JWT_SECRET'
Check (($jwtHolders -join ',') -eq 'auth-service,cart-service,order-service,product-service') "SEC-8 JWT_SECRET only in auth, cart, order and product (found: $($jwtHolders -join ','))"
# Secret-name check: catches envFrom secretRef and secret volumes, which the env-name check above would miss
$authHolders = Get-Holders 'auth-secrets'
Check (($authHolders -join ',') -eq 'auth-service,cart-service,order-service,product-service') "SEC-8 Secret auth-secrets only in auth, cart, order and product (found: $($authHolders -join ','))"
foreach ($svc in 'cart-service', 'order-service', 'product-service') {
    $d = Get-Doc 'Deployment' $svc
    Check ($d -match 'runAsNonRoot:\s*true' -and $d -match 'runAsUser:\s*10001' -and $d -notmatch 'runAsUser:\s*0\b') "SEC-10 $svc runs as non-root (10001)"
}

# REL-4: auth-service rolls out before the frontend
$iAuth = $text.IndexOf('name: auth-service, namespace: shopkube')
$iFront = $text.IndexOf('name: frontend, namespace: shopkube')
Check ($iAuth -ge 0 -and $iFront -gt $iAuth) 'REL-4 auth-service defined before frontend'

if ($failures.Count -gt 0) { Write-Host "`n$($failures.Count) check(s) failed"; exit 1 }
Write-Host "`nAll manifest checks passed"
