# REQ-002 REL-1: read-only smoke and day probe (GET requests only; changes no state).
# Checks AC-3 (no token -> 401), AC-4 (bad token -> 401) and AC-11 (public product reads). No health route is probed.
# When PROBE_TOKEN is set, also AC-1/AC-8 (own cart and orders), AC-6 (old user-in-path routes return 404) and
# cart latency (p95 < 300 ms, successful samples only).
# Login, add, checkout, the forwarded-token check (AC-14) and the user-token reserve 403 (AC-7, AC-12) write data
# or need POST: run them by hand (runbook).
#
# Usage:  powershell -ExecutionPolicy Bypass -File k8s/probe.ps1 [-BaseUrl http://<minikube-ip>:30080] [-Samples 20]
# Token:  optional, only from the environment: $env:PROBE_TOKEN = '<user JWT>'. Never pass it as an argument.
# Output: PASS/FAIL lines with status codes only. Tokens, headers, response bodies and URL credentials are never printed.
# Plain http is for the local minikube cluster only: a real token must not be sent over http to a remote host.
param(
    [string]$BaseUrl = $(if ($env:PROBE_BASE_URL) { $env:PROBE_BASE_URL } else { 'http://localhost:30080' }),
    [ValidateRange(1, 200)][int]$Samples = 20
)

$ErrorActionPreference = 'Stop'
$base = $BaseUrl.TrimEnd('/')
$token = $env:PROBE_TOKEN
$failures = New-Object System.Collections.Generic.List[string]

# Display name for the target: scheme, host and port only, so userinfo (user:pass@) in BaseUrl is never printed.
$shown = '(invalid url)'
$parsed = $null
if ([System.Uri]::TryCreate($base, [System.UriKind]::Absolute, [ref]$parsed)) {
    $shown = "$($parsed.Scheme)://$($parsed.Authority.Substring($parsed.Authority.LastIndexOf('@') + 1))"
}

function Check([bool]$ok, [string]$name) {
    if ($ok) { Write-Host "PASS  $name" } else { Write-Host "FAIL  $name"; $failures.Add($name) }
}

# GET only, no redirects followed (a token must not be replayed to another location). Returns the status code
# (0 on connection failure) and elapsed milliseconds. Never returns or prints the body.
function Get-Status([string]$Path, [string]$Bearer) {
    $headers = @{}
    if ($Bearer) { $headers['Authorization'] = "Bearer $Bearer" }
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    $code = 0
    try {
        $r = Invoke-WebRequest -Method Get -Uri "$base$Path" -Headers $headers -UseBasicParsing -TimeoutSec 10 -MaximumRedirection 0
        $code = [int]$r.StatusCode
    } catch {
        # Only the status code is read from the error; the message may echo the request, so it is dropped.
        if ($_.Exception.Response) { $code = [int]$_.Exception.Response.StatusCode }
    }
    $sw.Stop()
    return [pscustomobject]@{ Code = $code; Ms = $sw.Elapsed.TotalMilliseconds }
}

function Expect([string]$Path, [int[]]$Codes, [string]$Name, [string]$Bearer = '') {
    $res = Get-Status $Path $Bearer
    Check ($Codes -contains $res.Code) "$Name (GET $Path -> $($res.Code), want $($Codes -join '/'))"
}

Write-Host "Probe target: $shown (read-only)"

# AC-11: public route
Expect '/api/products' @(200) 'AC-11 public product list'

# Not a REQ-002 AC: the auth service's own /me route must also reject a missing token.
Expect '/api/auth/me' @(401) 'Extra: auth /me without token'

# AC-3 (no token) and AC-4 (bad token)
foreach ($p in '/api/cart/me', '/api/orders/me') {
    Expect $p @(401) "AC-3 no token on $p"
    Expect $p @(401) "AC-4 bad token on $p" 'not.a.valid-token'
}

# AC-1, AC-8, AC-6: caller's own data, with cart latency
if ($token) {
    # AC-6: old user-in-path routes are gone. Needs a valid token: without one every request is 401 and
    # the check could not fail on a regression. With a token the old path must be 404, not data or 403.
    foreach ($p in '/api/cart/probe-other-user', '/api/orders/probe-other-user') {
        Expect $p @(404) "AC-6 old route $p is gone" $token
    }
    Expect '/api/cart/me' @(200) 'AC-1 own cart with user token' $token
    Expect '/api/orders/me' @(200) 'AC-8 own orders with user token' $token

    # Warm-up call (not timed), then time successful (200) samples only: errors are fast and would hide slowness.
    $null = Get-Status '/api/cart/me' $token
    $times = @()
    $bad = 0
    for ($i = 0; $i -lt $Samples; $i++) {
        $s = Get-Status '/api/cart/me' $token
        if ($s.Code -eq 200) { $times += $s.Ms } else { $bad++ }
    }
    Check ($bad -eq 0) "Latency samples all returned 200 ($bad of $Samples did not)"
    if ($times.Count -gt 0) {
        $sorted = @($times | Sort-Object)
        $p95 = $sorted[[math]::Min($sorted.Count - 1, [math]::Ceiling($sorted.Count * 0.95) - 1)]
        Check ($p95 -lt 300) ("Latency cart p95 {0:N0} ms over {1} successful calls, want < 300" -f $p95, $times.Count)
    } else {
        Check $false 'Latency cart p95: no successful samples'
    }
} else {
    Write-Host 'SKIP  token checks (set PROBE_TOKEN in the environment to run them)'
}

if ($failures.Count -gt 0) { Write-Host "`n$($failures.Count) check(s) failed"; exit 1 }
Write-Host "`nAll probe checks passed"
