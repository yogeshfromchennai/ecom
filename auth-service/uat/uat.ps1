# REQ-001 TEST-2: UAT for auth-service (spec UAT scenarios 1-3, plus the 413 and 429 limits).
# Windows PowerShell 5.1 or later. Creates one throwaway CUSTOMER account per run.
#
# Usage, from the repo root (first: kubectl --context minikube -n shopkube port-forward svc/frontend 8081:80):
#   powershell -ExecutionPolicy Bypass -File auth-service/uat/uat.ps1
#   ... -RestartPod                          also delete the auth-service pod (scenario 3)
#   ... -BaseUrl http://localhost:8080/auth -SkipRateLimit      service without nginx; first:
#       kubectl --context minikube -n shopkube port-forward svc/auth-service 8080:8080
#   ... -AllowSkips                          accept a partial run (exit 0 despite SKIP lines)
#
# Seeded admin (scenario 3): set UAT_ADMIN_USERNAME and UAT_ADMIN_PASSWORD in the environment,
# or from an open session run: .\auth-service\uat\uat.ps1 -AdminCredential (Get-Credential)
#
# Nothing is changed in a cluster without -RestartPod. A non-local BaseUrl needs -AllowRemote;
# never point this at production. -RestartPod requires the current kubectl context to be KubeContext.
# SKIP lines were not tested. Exit code: 0 all checks ran and passed, 1 a check failed,
# 2 nothing failed but something was skipped (0 instead with -AllowSkips).
[CmdletBinding()]
param(
    [string]$BaseUrl = 'http://localhost:8081/api/auth',
    [System.Management.Automation.PSCredential]$AdminCredential,
    [switch]$RestartPod,
    [string]$KubeContext = 'minikube',
    [string]$Namespace = 'shopkube',
    [switch]$SkipRateLimit,
    [switch]$AllowRemote,
    [switch]$AllowSkips
)

$ErrorActionPreference = 'Stop'

$BaseUrl = $BaseUrl.TrimEnd('/')
$uri = [Uri]$BaseUrl
if (-not $uri.IsAbsoluteUri -or $uri.Scheme -notin 'http', 'https') { throw "BaseUrl must be an http(s) URL: $BaseUrl" }
if (-not $uri.IsLoopback -and -not $AllowRemote) {
    throw "BaseUrl '$BaseUrl' is not local. Pass -AllowRemote only for a test environment, never production."
}

# The port-forward follows the current context; the restart must hit that same cluster.
if ($RestartPod) {
    $currentContext = & kubectl config current-context
    if ($LASTEXITCODE -or "$currentContext" -cne $KubeContext) {
        throw "Current kubectl context '$currentContext' is not '$KubeContext'. Switch context or pass -KubeContext."
    }
}

$adminName = $env:UAT_ADMIN_USERNAME
$adminPassword = $env:UAT_ADMIN_PASSWORD
if ($AdminCredential) {
    $adminName = $AdminCredential.UserName
    $adminPassword = $AdminCredential.GetNetworkCredential().Password
}

Add-Type -AssemblyName System.Net.Http
[System.Net.ServicePointManager]::DefaultConnectionLimit = 64
[System.Net.ServicePointManager]::Expect100Continue = $false
$handler = New-Object System.Net.Http.HttpClientHandler
$handler.UseProxy = -not $uri.IsLoopback
$handler.AllowAutoRedirect = $false   # never follow a redirect off the checked host with credentials
$client = New-Object System.Net.Http.HttpClient($handler)
$client.Timeout = [TimeSpan]::FromSeconds(15)

$script:passed = 0
$script:failed = 0
$script:skipped = 0

# Printed details must never carry a token.
function Hide-Token([string]$text) { $text -replace '"token"\s*:\s*"[^"]*"', '"token":"<redacted>"' }

function Check([bool]$ok, [string]$name, [string]$detail = '') {
    if ($ok) { Write-Host "PASS  $name"; $script:passed++; return }
    $script:failed++
    if ($detail) { $name = "$name -- $(Hide-Token $detail)" }
    Write-Host "FAIL  $name" -ForegroundColor Red
}

function Skip([string]$name) {
    $script:skipped++
    Write-Host "SKIP  $name" -ForegroundColor Yellow
}

function New-Request([string]$method, [string]$path, [string]$body, [string]$token) {
    $request = New-Object System.Net.Http.HttpRequestMessage((New-Object System.Net.Http.HttpMethod($method)), "$BaseUrl$path")
    if ($body) {
        $request.Content = New-Object System.Net.Http.StringContent($body, [System.Text.Encoding]::UTF8, 'application/json')
    }
    if ($token) { [void]$request.Headers.TryAddWithoutValidation('Authorization', "Bearer $token") }
    return $request
}

function Read-Response($response) {
    $bytes = $response.Content.ReadAsByteArrayAsync().GetAwaiter().GetResult()
    return [pscustomobject]@{
        Status = [int]$response.StatusCode
        Body   = [System.Text.Encoding]::UTF8.GetString($bytes)
        Bytes  = [Convert]::ToBase64String($bytes)
        Type   = [string]$response.Content.Headers.ContentType
    }
}

function Send([string]$method, [string]$path, [string]$body = '', [string]$token = '') {
    # Login and register are limited to 5 r/s (SEC-1); stay under it outside the 429 check.
    if ($method -eq 'POST') { Start-Sleep -Milliseconds 250 }
    $request = New-Request $method $path $body $token
    return Read-Response ($client.SendAsync($request).GetAwaiter().GetResult())
}

# Starts $count identical requests at once: sequential calls can be too slow to reach the limit.
function Send-Burst([int]$count, [string]$method, [string]$path, [string]$body = '', [string]$token = '') {
    $tasks = @(for ($i = 0; $i -lt $count; $i++) { $client.SendAsync((New-Request $method $path $body $token)) })
    [System.Threading.Tasks.Task]::WaitAll([System.Threading.Tasks.Task[]]$tasks)
    foreach ($task in $tasks) { Read-Response $task.Result }
}

function ConvertTo-Credentials([string]$name, [string]$password) {
    return @{ username = $name; password = $password } | ConvertTo-Json -Compress
}

function Get-Roles($object) { return (@($object.roles) -join ',') }

function ConvertFrom-Base64Url([string]$value) {
    $b64 = $value.Replace('-', '+').Replace('_', '/')
    $b64 = $b64.PadRight($b64.Length + ((4 - $b64.Length % 4) % 4), '=')
    return [System.Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($b64)) | ConvertFrom-Json
}

function Invoke-Scenario([string]$title, [scriptblock]$steps) {
    Write-Host "`n$title" -ForegroundColor Cyan
    try { & $steps }
    catch { Check $false "$title stopped" $_.Exception.GetBaseException().Message }
}

function Get-AuthPodIds {
    $ids = & kubectl --context $KubeContext -n $Namespace get pod -l app=auth-service -o 'jsonpath={.items[*].metadata.uid}'
    if ($LASTEXITCODE) { throw "kubectl get pod failed (context $KubeContext)" }
    return @("$ids" -split '\s+' | Where-Object { $_ })
}

function Restart-AuthPod {
    $before = Get-AuthPodIds
    if ($before.Count -eq 0) { throw "no auth-service pod in namespace $Namespace (context $KubeContext)" }
    $timer = [System.Diagnostics.Stopwatch]::StartNew()
    & kubectl --context $KubeContext -n $Namespace delete pod -l app=auth-service | Out-Host
    if ($LASTEXITCODE) { throw 'kubectl delete pod failed' }
    & kubectl --context $KubeContext -n $Namespace rollout status deploy/auth-service --timeout=180s | Out-Host
    if ($LASTEXITCODE) { throw 'auth-service did not become ready' }
    $kept = @(Get-AuthPodIds | Where-Object { $before -contains $_ })
    Check ($kept.Count -eq 0) 'the auth-service pod was replaced'

    # An empty body is answered 400 by the service without hashing; 502/503/504 means not routed yet.
    $status = 0
    while ($status -ne 400 -and $timer.Elapsed.TotalSeconds -lt 180) {
        Start-Sleep -Seconds 1
        try { $status = (Send 'POST' '/login' '{}').Status } catch { $status = 0 }
    }
    # Timed from the delete. Spec section 3: RTO for a pod restart is under 60 s.
    $seconds = $timer.Elapsed.TotalSeconds
    Check ($status -eq 400) "auth-service answers again after $([int]$seconds) s" "last status $status"
    Check ($status -eq 400 -and $seconds -le 60) 'auth-service recovers within 60 s (RTO)' "took $([Math]::Round($seconds, 1)) s, last status $status"
}

# Random per run; meets BR-1 and BR-2. Never printed.
$userName = 'uat-' + [guid]::NewGuid().ToString('N').Substring(0, 12)
$userPassword = 'Aa1' + [guid]::NewGuid().ToString('N')
$userToken = ''

Write-Host "Target: $BaseUrl"
Write-Host "Throwaway user: $userName"

Invoke-Scenario 'Scenario 1: register, login, me (AC-1, AC-2, AC-10, AC-16)' {
    $credentials = ConvertTo-Credentials $userName $userPassword

    $register = Send 'POST' '/register' $credentials
    Check ($register.Status -eq 201) 'register returns 201' "status $($register.Status) $($register.Body)"
    $view = $register.Body | ConvertFrom-Json
    Check ($view.username -ceq $userName -and (Get-Roles $view) -ceq 'CUSTOMER') 'register returns the user with role CUSTOMER' $register.Body
    $fields = @($view.PSObject.Properties.Name | Sort-Object) -join ','
    Check ($fields -ceq 'roles,username') 'register returns no password or hash field' "fields: $fields"

    $login = Send 'POST' '/login' $credentials
    Check ($login.Status -eq 200) 'login returns 200' "status $($login.Status) $($login.Body)"
    $session = $login.Body | ConvertFrom-Json
    Check ((Get-Roles $session) -ceq 'CUSTOMER') 'login returns role CUSTOMER' "roles: $(Get-Roles $session)"
    Check (-not $login.Body.Contains($userPassword) -and -not $login.Body.Contains('$2')) 'login response holds no password or hash'

    $parts = ([string]$session.token).Split('.')
    Check ($parts.Count -eq 3) 'token has three JWT parts'
    Set-Variable -Name userToken -Scope Script -Value ([string]$session.token)

    # The signature is not verified here (the key stays in the cluster); /me below proves the service accepts it.
    $header = ConvertFrom-Base64Url $parts[0]
    $claims = ConvertFrom-Base64Url $parts[1]
    Check ($header.alg -ceq 'HS256') 'token alg is HS256' "alg: $($header.alg)"
    Check ($claims.sub -ceq $userName) 'token sub is the username' "sub: $($claims.sub)"
    Check ((Get-Roles $claims) -ceq 'CUSTOMER') 'token roles is CUSTOMER' "roles: $(Get-Roles $claims)"
    $lifetime = [long]$claims.exp - [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
    Check ($lifetime -gt 3480 -and $lifetime -lt 3720) 'token expires about 1 hour ahead' "seconds left: $lifetime"

    # Taken from the raw body: newer PowerShell versions turn the string into a DateTime.
    $expiresAt = [regex]::Match($login.Body, '"expiresAt"\s*:\s*"([^"]+Z)"').Groups[1].Value
    Check ($expiresAt -ne '' -and [DateTimeOffset]::Parse($expiresAt, [Globalization.CultureInfo]::InvariantCulture).ToUnixTimeSeconds() -eq [long]$claims.exp) 'expiresAt is UTC and equals token exp (BR-6)' "expiresAt: $expiresAt"

    $me = Send 'GET' '/me' '' $userToken
    Check ($me.Status -eq 200) 'me returns 200' "status $($me.Status) $($me.Body)"
    $current = $me.Body | ConvertFrom-Json
    Check ($current.username -ceq $userName -and (Get-Roles $current) -ceq 'CUSTOMER') 'me matches the registered user' $me.Body
}

Invoke-Scenario 'Scenario 2: identical 401 (AC-6, AC-7)' {
    $wrong = Send 'POST' '/login' (ConvertTo-Credentials $userName "${userPassword}x")
    $unknown = Send 'POST' '/login' (ConvertTo-Credentials "$userName-none" $userPassword)
    Check ($wrong.Status -eq 401) 'wrong password returns 401' "status $($wrong.Status) $($wrong.Body)"
    Check ($unknown.Status -eq 401) 'unknown user returns 401' "status $($unknown.Status) $($unknown.Body)"
    Check ($wrong.Body -ceq '{"error":"Invalid username or password"}') '401 body is the fixed message' $wrong.Body
    Check ($wrong.Bytes -ceq $unknown.Bytes -and $wrong.Type -ceq $unknown.Type) '401 bodies and content types are identical' "$($wrong.Type) $($wrong.Body) | $($unknown.Type) $($unknown.Body)"
}

Invoke-Scenario 'Body limit: 413 over 1 KB (SEC-9)' {
    $large = ConvertTo-Credentials $userName ('a1' * 1024)
    foreach ($path in '/register', '/login') {
        $response = Send 'POST' $path $large
        Check ($response.Status -eq 413 -and $response.Body -ceq '{"error":"Request too large"}') "$path over 1 KB returns 413 JSON" "status $($response.Status) $($response.Body)"
    }
}

Invoke-Scenario 'Scenario 3: seeded admin and users survive a pod restart (AC-12, AC-15)' {
    $hasAdmin = [bool]($adminName -and $adminPassword)
    $adminCheck = {
        param([string]$when)
        $login = Send 'POST' '/login' (ConvertTo-Credentials $adminName $adminPassword)
        $roles = ''
        if ($login.Status -eq 200) { $roles = Get-Roles ($login.Body | ConvertFrom-Json) }
        Check ($roles -ceq 'ADMIN') "admin logs in with role ADMIN $when" "status $($login.Status), roles '$roles'"
    }

    if ($hasAdmin) { & $adminCheck 'before the restart' }
    else { Skip 'admin login: set UAT_ADMIN_USERNAME and UAT_ADMIN_PASSWORD, or pass -AdminCredential' }

    if (-not $RestartPod) {
        Skip 'pod restart: pass -RestartPod to delete the auth-service pod'
        return
    }
    Restart-AuthPod

    $login = Send 'POST' '/login' (ConvertTo-Credentials $userName $userPassword)
    Check ($login.Status -eq 200) 'the registered user still logs in after the restart' "status $($login.Status) $($login.Body)"
    if ($userToken) {
        $me = Send 'GET' '/me' '' $userToken
        Check ($me.Status -eq 200) 'the token issued before the restart is still accepted' "status $($me.Status) $($me.Body)"
    }
    else { Skip 'old token after the restart: scenario 1 issued none' }
    if ($hasAdmin) { & $adminCheck 'after the restart' }
    else { Skip 'admin login after the restart: no admin credentials' }
}

# Last, so the throttle it triggers cannot fail the other checks.
Invoke-Scenario 'Rate limit: 429 on login and register (SEC-1)' {
    if ($SkipRateLimit) {
        Skip '429: -SkipRateLimit (the limit is in nginx, not in the service)'
        return
    }
    foreach ($path in '/login', '/register') {
        Start-Sleep -Seconds 3   # let the burst allowance refill
        # An empty object is cheap (400) and creates nothing.
        $responses = @(Send-Burst 40 'POST' $path '{}')
        $limited = @($responses | Where-Object { $_.Status -eq 429 })
        $other = @($responses | Where-Object { $_.Status -ne 429 -and $_.Status -ne 400 })
        Check ($limited.Count -gt 0) "$path burst is throttled ($($limited.Count) of $($responses.Count) got 429)"
        if ($limited.Count -gt 0) {
            Check ($limited[0].Body -ceq '{"error":"Too many requests"}') "$path 429 body is JSON" $limited[0].Body
        }
        Check ($other.Count -eq 0) "$path burst has no other errors" "statuses: $(@($other.Status | Sort-Object -Unique) -join ',')"
    }
    # With the scenario 1 token the burst takes the authenticated path; without one, 401 is expected.
    $expected = if ($userToken) { 200 } else { 401 }
    $me = @(Send-Burst 40 'GET' '/me' '' $userToken)
    Check (@($me | Where-Object { $_.Status -ne $expected }).Count -eq 0) 'me is not rate limited' "statuses: $(@($me.Status | Sort-Object -Unique) -join ',')"
}

$client.Dispose()
Write-Host "`n$($script:passed) passed, $($script:failed) failed, $($script:skipped) skipped"
Write-Host "Cleanup (optional): kubectl -n $Namespace exec deploy/redis -- redis-cli del auth:user:$userName"
if ($script:skipped -gt 0) { Write-Host 'NOT FULLY VERIFIED: skipped checks were not tested' -ForegroundColor Yellow }
if ($script:failed -gt 0) { exit 1 }
if ($script:skipped -gt 0 -and -not $AllowSkips) { exit 2 }
exit 0
