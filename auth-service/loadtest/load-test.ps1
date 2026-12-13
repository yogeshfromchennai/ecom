<#
.SYNOPSIS
  REQ-001 TEST-1: latency and capacity load test for auth-service (register, login, me).

.DESCRIPTION
  Phases, in order:
    1. Smoke: register, login and me once; stops here if the service is not working.
    2. Capacity: register -UserCount users, then log in a sample of them; all must succeed.
    3. Latency: register and login mixed at -MixedRate req/s; p95 of each under 500 ms.
    4. Latency: /auth/me at -MeRate req/s with a valid token; p95 under 100 ms.
    5. Optional (-CheckRedisMemory): Redis used memory under 80% of its 128 Mi limit (minikube only).

  Run it by hand against a local or minikube instance, never in CI and never against production.
  By default only loopback addresses are accepted.

  Target auth-service directly, not through nginx: nginx limits register and login to 5 r/s per client IP
  (SEC-1), below the 10 req/s of this test. On minikube:
      kubectl --context minikube -n shopkube port-forward svc/auth-service 8080:8080

  Requests are sent from this machine, so the figures are client-side and include the port-forward.

  Every run creates users named lt-<run id>-*, and the API cannot delete them. To remove them on minikube:
      kubectl --context minikube -n shopkube exec deploy/redis -- sh -c 'redis-cli --scan --pattern "auth:user:lt-*" | xargs -r redis-cli del'

  Exit code: 0 all targets met, 1 a target was missed, 2 the test could not run.

.PARAMETER BaseUrl
  URL in front of /auth. Default: LOADTEST_BASE_URL, else http://localhost:8080.

.PARAMETER Password
  Password for the throwaway users (8-72 characters, a letter and a digit). Default: LOADTEST_PASSWORD,
  else a random one for this run. It is never printed. To choose one, prefer LOADTEST_PASSWORD: a value given
  on the command line shows in the process list and shell history.

.PARAMETER AllowNonLocalHost
  Accept a BaseUrl that is not a loopback address, as long as it resolves only to private IPv4 addresses
  (10/8, 172.16/12, 192.168/16; for example a minikube node IP).

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File auth-service/loadtest/load-test.ps1 -CheckRedisMemory

.EXAMPLE
  # Short trial run of the script itself; its figures do not count as TEST-1.
  powershell -ExecutionPolicy Bypass -File auth-service/loadtest/load-test.ps1 -UserCount 20 -SampleLogins 5 -MixedSeconds 5 -MeSeconds 2
#>
[CmdletBinding()]
param(
    [string]$BaseUrl = $(if ($env:LOADTEST_BASE_URL) { $env:LOADTEST_BASE_URL } else { 'http://localhost:8080' }),
    [string]$Password = $env:LOADTEST_PASSWORD,
    [ValidateRange(1, 10000)][int]$UserCount = 10000,
    [ValidateRange(1, 10000)][int]$SampleLogins = 200,
    [ValidateRange(1, 64)][int]$SeedConcurrency = 8,
    [ValidateRange(1, 100)][int]$MixedRate = 10,
    [ValidateRange(1, 600)][int]$MixedSeconds = 120,
    [ValidateRange(1, 200)][int]$MeRate = 50,
    [ValidateRange(1, 600)][int]$MeSeconds = 60,
    [switch]$CheckRedisMemory,
    [switch]$AllowNonLocalHost
)

Set-StrictMode -Version 2
$ErrorActionPreference = 'Stop'

function Stop-Run([string]$Message) {
    Write-Host "ERROR: $Message"
    exit 2
}

trap {
    Write-Host "ERROR: $($_.Exception.Message)"
    exit 2
}

# --- Arguments ---------------------------------------------------------------------------------------------------

$uri = $null
if (-not [Uri]::TryCreate($BaseUrl, [UriKind]::Absolute, [ref]$uri) -or @('http', 'https') -notcontains $uri.Scheme) {
    Stop-Run 'BaseUrl must be an absolute http or https URL.'
}
if ($uri.UserInfo) { Stop-Run 'BaseUrl must not contain credentials.' }
if (-not $uri.IsLoopback) {
    if (-not $AllowNonLocalHost) {
        Stop-Run "Refusing to load test '$($uri.Host)': not a local address. Never run this against production; for a minikube address add -AllowNonLocalHost."
    }
    foreach ($address in [Net.Dns]::GetHostAddresses($uri.DnsSafeHost)) {
        $b = $address.GetAddressBytes()
        $isPrivate = $b.Length -eq 4 -and ($b[0] -eq 10 -or ($b[0] -eq 172 -and $b[1] -ge 16 -and $b[1] -le 31) -or
            ($b[0] -eq 192 -and $b[1] -eq 168))
        if (-not $isPrivate -and -not [Net.IPAddress]::IsLoopback($address)) {
            Stop-Run "Refusing to load test '$($uri.Host)': $address is not a private address."
        }
    }
}
if (-not $Password) {
    $Password = 'Lt1-' + [Guid]::NewGuid().ToString('N')
}
if ($Password.Length -lt 8 -or $Password.Length -gt 72 -or $Password -notmatch '[A-Za-z]' -or $Password -notmatch '[0-9]') {
    Stop-Run 'The password must be 8-72 characters and contain a letter and a digit (BR-2).'
}

# --- HTTP runner -------------------------------------------------------------------------------------------------
# Compiled, because PowerShell cannot time many requests in flight at once accurately.

$source = @'
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Threading;
using System.Threading.Tasks;

namespace ShopKube.LoadTest
{
    public class Call
    {
        public string Kind;
        public string Method;
        public string Path;
        public string Json;
        public string Token;
        public int Status;      // 0 when no response arrived
        public double Millis;
        public string Body;
        public string Error;
    }

    public class Runner
    {
        private readonly HttpClient client;
        private readonly string baseUrl;

        public Runner(string baseUrl, int timeoutSeconds)
        {
            // No redirects and no proxy: requests must not leave for any host other than the one checked.
            HttpClientHandler handler = new HttpClientHandler();
            handler.AllowAutoRedirect = false;
            handler.UseProxy = false;
            this.client = new HttpClient(handler);
            this.client.Timeout = TimeSpan.FromSeconds(timeoutSeconds);
            this.client.DefaultRequestHeaders.ExpectContinue = false;
            this.baseUrl = baseUrl.TrimEnd('/');
        }

        // Open loop: request i is due at i / ratePerSecond, however slow earlier requests are. Its latency counts
        // from that due time, so a client that falls behind does not hide the delay.
        public void AtRate(Call[] calls, double ratePerSecond)
        {
            List<Task> running = new List<Task>();
            Stopwatch clock = Stopwatch.StartNew();
            for (int i = 0; i < calls.Length; i++)
            {
                double due = i * 1000.0 / ratePerSecond;
                int wait = (int)(due - clock.ElapsedMilliseconds);
                if (wait > 0) { Thread.Sleep(wait); }
                Call call = calls[i];
                running.Add(Task.Run(() => Send(call, clock, due)));
            }
            Task.WaitAll(running.ToArray());
        }

        // Closed loop: at most 'concurrency' requests in flight.
        public void Concurrently(Call[] calls, int concurrency)
        {
            SemaphoreSlim slots = new SemaphoreSlim(concurrency);
            List<Task> running = new List<Task>();
            foreach (Call item in calls)
            {
                slots.Wait();
                Call call = item;
                running.Add(Task.Run(async () =>
                {
                    try { await Send(call, Stopwatch.StartNew(), 0).ConfigureAwait(false); }
                    finally { slots.Release(); }
                }));
            }
            Task.WaitAll(running.ToArray());
        }

        private async Task Send(Call call, Stopwatch clock, double startMillis)
        {
            try
            {
                using (HttpRequestMessage request = new HttpRequestMessage(new HttpMethod(call.Method), baseUrl + call.Path))
                {
                    if (call.Json != null) { request.Content = new StringContent(call.Json, Encoding.UTF8, "application/json"); }
                    if (call.Token != null) { request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", call.Token); }
                    using (HttpResponseMessage response = await client.SendAsync(request).ConfigureAwait(false))
                    {
                        call.Body = await response.Content.ReadAsStringAsync().ConfigureAwait(false);
                        call.Status = (int)response.StatusCode;
                    }
                }
            }
            catch (Exception failure)
            {
                call.Error = failure.GetBaseException().Message;
            }
            call.Millis = clock.Elapsed.TotalMilliseconds - startMillis;
        }
    }
}
'@

if (-not ('ShopKube.LoadTest.Runner' -as [type])) {
    if ($PSVersionTable.PSVersion.Major -lt 6) {
        Add-Type -AssemblyName System.Net.Http
        Add-Type -TypeDefinition $source -ReferencedAssemblies 'System.Net.Http'
    } else {
        Add-Type -TypeDefinition $source
    }
}
if ($PSVersionTable.PSVersion.Major -lt 6) {
    # Windows PowerShell allows 2 connections per host by default, which would queue requests and inflate latency.
    [Net.ServicePointManager]::DefaultConnectionLimit = 512
    [Net.ServicePointManager]::Expect100Continue = $false
    [Net.ServicePointManager]::UseNagleAlgorithm = $false
}

$runner = [ShopKube.LoadTest.Runner]::new($BaseUrl, 30)
$runId = [Guid]::NewGuid().ToString('N').Substring(0, 8)
$failures = New-Object System.Collections.Generic.List[string]

# --- Helpers -----------------------------------------------------------------------------------------------------

function New-Call([string]$Kind, [string]$Method, [string]$Path, [string]$Json, [string]$Token) {
    $call = New-Object ShopKube.LoadTest.Call
    $call.Kind = $Kind
    $call.Method = $Method
    $call.Path = $Path
    if ($Json) { $call.Json = $Json }
    if ($Token) { $call.Token = $Token }
    return $call
}

function New-CredentialCall([string]$Kind, [string]$Username) {
    $json = @{ username = $Username; password = $Password } | ConvertTo-Json -Compress
    return New-Call $Kind 'POST' "/auth/$Kind" $json ''
}

function Invoke-Once($Call, [int]$Expected) {
    $runner.Concurrently([ShopKube.LoadTest.Call[]]@($Call), 1)
    if ($Call.Status -ne $Expected) {
        Stop-Run "Smoke check failed: $($Call.Method) $($Call.Path) expected $Expected, got $($Call.Status) $($Call.Error)"
    }
    return $Call.Body | ConvertFrom-Json
}

# Records a failure for every call that did not get the expected status.
function Test-Status($Calls, [int]$Expected, [string]$Phase) {
    $bad = @($Calls | Where-Object { $_.Status -ne $Expected })
    if ($bad.Count -eq 0) { return }
    $summary = ($bad | Group-Object Status | ForEach-Object { "$($_.Count) x $($_.Name)" }) -join ', '
    $failures.Add("$Phase`: $($bad.Count) of $(@($Calls).Count) requests did not return $Expected ($summary; 0 = no response)")
    $first = @($bad | Where-Object { $_.Error })
    if ($first.Count -gt 0) { Write-Host "  first transport error: $($first[0].Error)" }
    if (@($bad | Where-Object { $_.Status -eq 429 }).Count -gt 0) {
        Write-Host '  429 comes from the nginx rate limit: point -BaseUrl at auth-service itself.'
    }
}

function Test-Latency($Calls, [string]$Name, [int]$TargetMillis) {
    $times = @($Calls | ForEach-Object { $_.Millis } | Sort-Object)
    $p = @{}
    foreach ($percent in 50, 95, 99) {
        $p[$percent] = $times[[Math]::Max(0, [int][Math]::Ceiling($times.Count * $percent / 100.0) - 1)]
    }
    Write-Host ('  {0,-8} n={1,-5} p50={2:N0} ms  p95={3:N0} ms  p99={4:N0} ms  max={5:N0} ms  (target p95 < {6} ms)' -f `
            $Name, $times.Count, $p[50], $p[95], $p[99], $times[$times.Count - 1], $TargetMillis)
    if ($p[95] -ge $TargetMillis) {
        $failures.Add(('{0}: p95 {1:N0} ms is not under {2} ms' -f $Name, $p[95], $TargetMillis))
    }
}

function Get-RedisUsedMiB {
    # The context is pinned so that a kubectl pointing at another cluster is never touched.
    $info = & kubectl --context minikube -n shopkube exec deploy/redis -- redis-cli info memory
    if ($LASTEXITCODE -ne 0) { Stop-Run 'Could not read Redis memory from minikube.' }
    $used = [regex]::Match(($info -join "`n"), '(?m)^used_memory:(\d+)')
    if (-not $used.Success) { Stop-Run 'Redis did not report used_memory.' }
    return [double]$used.Groups[1].Value / 1MB
}

# --- 1. Smoke ----------------------------------------------------------------------------------------------------

Write-Host "Target $BaseUrl, run id $runId"
Write-Host 'Smoke: register, login, me'
$probe = "lt-$runId-probe"
$null = Invoke-Once (New-CredentialCall 'register' $probe) 201
$token = (Invoke-Once (New-CredentialCall 'login' $probe) 200).token
$me = Invoke-Once (New-Call 'me' 'GET' '/auth/me' '' $token) 200
if ($me.username -ne $probe) { Stop-Run '/auth/me did not return the user that logged in.' }
# Fail now, not after the load phases, if Redis cannot be read.
if ($CheckRedisMemory) { $null = Get-RedisUsedMiB }

# --- 2. Capacity -------------------------------------------------------------------------------------------------

Write-Host "Capacity: registering $UserCount users, $SeedConcurrency at a time"
$users = @(1..$UserCount | ForEach-Object { 'lt-{0}-s{1}' -f $runId, $_ })
$batchSize = 1000
for ($start = 0; $start -lt $UserCount; $start += $batchSize) {
    $end = [Math]::Min($start + $batchSize, $UserCount) - 1
    $batch = [ShopKube.LoadTest.Call[]]@($users[$start..$end] | ForEach-Object { New-CredentialCall 'register' $_ })
    $runner.Concurrently($batch, $SeedConcurrency)
    Test-Status $batch 201 "seed users $($start + 1)-$($end + 1)"
    if (@($batch | Where-Object { $_.Status -eq 201 }).Count -eq 0) {
        Stop-Run "No user in $($start + 1)-$($end + 1) could be registered."
    }
    Write-Host "  $($end + 1) / $UserCount"
}

$sampleSize = [Math]::Min($SampleLogins, $UserCount)
Write-Host "Capacity: logging in $sampleSize of them, spread over the whole set"
$sample = [ShopKube.LoadTest.Call[]]@(0..($sampleSize - 1) | ForEach-Object {
        New-CredentialCall 'login' $users[[int][Math]::Floor($_ * $UserCount / $sampleSize)]
    })
$runner.Concurrently($sample, $SeedConcurrency)
Test-Status $sample 200 'sample logins'

# --- 3. Latency: register and login ------------------------------------------------------------------------------

$total = $MixedRate * $MixedSeconds
Write-Host "Latency: register and login, $MixedRate req/s for $MixedSeconds s"
$mixed = [ShopKube.LoadTest.Call[]]@(0..($total - 1) | ForEach-Object {
        if ($_ % 2 -eq 0) {
            New-CredentialCall 'register' "lt-$runId-m$_"
        } else {
            New-CredentialCall 'login' $users[[int][Math]::Floor($_ / 2) % $UserCount]
        }
    })
$runner.AtRate($mixed, $MixedRate)
foreach ($kind in @(@{ Name = 'register'; Status = 201 }, @{ Name = 'login'; Status = 200 })) {
    $calls = @($mixed | Where-Object { $_.Kind -eq $kind.Name })
    if ($calls.Count -eq 0) { continue }
    Test-Status $calls $kind.Status "$($kind.Name) under load"
    Test-Latency $calls $kind.Name 500
}

# --- 4. Latency: me ----------------------------------------------------------------------------------------------

# A fresh token: seeding can take long enough for the first one to get close to expiry.
$token = (Invoke-Once (New-CredentialCall 'login' $probe) 200).token
Write-Host "Latency: me, $MeRate req/s for $MeSeconds s"
$meCalls = [ShopKube.LoadTest.Call[]]@(1..($MeRate * $MeSeconds) | ForEach-Object { New-Call 'me' 'GET' '/auth/me' '' $token })
$runner.AtRate($meCalls, $MeRate)
Test-Status $meCalls 200 'me under load'
Test-Latency $meCalls 'me' 100

# --- 5. Redis memory ---------------------------------------------------------------------------------------------

if ($CheckRedisMemory) {
    $usedMiB = Get-RedisUsedMiB
    $limitMiB = 128 * 0.8
    Write-Host ('Redis used memory: {0:N1} MiB (target < {1:N1} MiB)' -f $usedMiB, $limitMiB)
    if ($usedMiB -ge $limitMiB) { $failures.Add(('Redis memory {0:N1} MiB is not under {1:N1} MiB' -f $usedMiB, $limitMiB)) }
} else {
    Write-Host 'Redis memory: not checked (use -CheckRedisMemory on minikube)'
}

# --- Result ------------------------------------------------------------------------------------------------------

if ($UserCount -lt 10000 -or $MixedRate -lt 10 -or $MixedSeconds -lt 120 -or $MeRate -lt 50 -or $MeSeconds -lt 60) {
    Write-Host 'NOTE: reduced load; this run does not count as TEST-1.'
}
if ($failures.Count -gt 0) {
    Write-Host 'FAIL'
    $failures | ForEach-Object { Write-Host "  - $_" }
    exit 1
}
Write-Host 'PASS'
exit 0
