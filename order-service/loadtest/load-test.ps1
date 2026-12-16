<#
.SYNOPSIS
  REQ-002 TEST-1: latency load test for the cart and checkout routes (/cart/me..., /orders/me/checkout).

.DESCRIPTION
  Phases, in order:
    1. Smoke: register and log in one user, read its cart; stops here if the services are not working.
    2. Setup: register -UserCount throwaway users and log each in for a token (auth-service).
    3. Warm-up: a short cart run whose figures are discarded.
    4. Cart: -CartRate req/s for -CartSeconds, spread over the users (GET, add item, remove item through
       /cart/me); p95 under 300 ms and every request succeeds.
    5. Checkout: -CheckoutRounds rounds. Each round adds one unit of a product to every user's cart (not timed),
       then every user checks out once at -CheckoutRate req/s; p95 under 1000 ms and every request succeeds.
       Defaults give 20 users x 8 rounds = 160 one-unit checkouts. No single seeded product has that stock
       (fresh product-service: ids 1-6 hold 25, 12, 8, 40, 60 and 18 = 163 units in all), so the units are
       spread over the products by their real stock, read from GET /products. Before anything is created, a
       stock pre-flight exits 2 when the products used hold fewer units than planned (reset: see below).

  Run it by hand against a local or minikube instance, never in CI and never against production.
  By default only loopback addresses are accepted.

  Each service is reached directly, not through nginx (nginx rate-limits register and login). On minikube,
  one window each:
      kubectl --context minikube -n shopkube port-forward svc/auth-service 8081:8080
      kubectl --context minikube -n shopkube port-forward svc/cart-service 8082:8080
      kubectl --context minikube -n shopkube port-forward svc/order-service 8083:8080
      kubectl --context minikube -n shopkube port-forward svc/product-service 8084:8080
  Requests are sent from this machine, so the figures are client-side and include the port-forward.
  The private-address check resolves each host name once; HttpClient resolves it again on each connection, so
  use IP addresses or localhost when it matters.

  Credentials: the password of the throwaway users comes from LOADTEST_PASSWORD, else a random one for this run.
  It is never printed. Tokens are held in memory only and never printed or written.

  Every run creates users named lt-<run id>-*, and the API cannot delete them. Checkouts create orders and
  reduce product stock; redeploy or reset product-service and clear the users on minikube afterwards:
      kubectl --context minikube -n shopkube exec deploy/redis -- sh -c 'redis-cli --scan --pattern auth:user:lt-* | xargs -r redis-cli del'
  (no inner double quotes: Windows PowerShell 5.1 drops them). Check it worked: this should print nothing:
      kubectl --context minikube -n shopkube exec deploy/redis -- redis-cli --scan --pattern auth:user:lt-*

  Exit code: 0 all targets met, 1 a target was missed, 2 the test could not run.

.PARAMETER AuthUrl
  URL in front of /auth. Default: LOADTEST_AUTH_URL, else http://localhost:8081.

.PARAMETER CartUrl
  URL in front of /cart. Default: LOADTEST_CART_URL, else http://localhost:8082.

.PARAMETER OrderUrl
  URL in front of /orders. Default: LOADTEST_ORDER_URL, else http://localhost:8083.

.PARAMETER Password
  Password for the throwaway users (8-72 characters, a letter and a digit). Default: LOADTEST_PASSWORD. Prefer the
  environment variable: a value given on the command line shows in the process list and shell history.

.PARAMETER ProductUrl
  URL in front of /products. Default: LOADTEST_PRODUCT_URL, else http://localhost:8084.

.PARAMETER ProductIds
  Restrict the checkouts to these product ids. Default: every product with stock.

.PARAMETER AllowNonLocalHost
  Accept URLs that are not loopback addresses, as long as they resolve only to private IPv4 addresses
  (10/8, 172.16/12, 192.168/16; for example a minikube node IP).

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File order-service/loadtest/load-test.ps1

.EXAMPLE
  # Short trial run of the script itself; its figures do not count as TEST-1.
  powershell -ExecutionPolicy Bypass -File order-service/loadtest/load-test.ps1 -CartSeconds 10 -CheckoutRounds 1
#>
[CmdletBinding()]
param(
    [string]$AuthUrl = $(if ($env:LOADTEST_AUTH_URL) { $env:LOADTEST_AUTH_URL } else { 'http://localhost:8081' }),
    [string]$CartUrl = $(if ($env:LOADTEST_CART_URL) { $env:LOADTEST_CART_URL } else { 'http://localhost:8082' }),
    [string]$OrderUrl = $(if ($env:LOADTEST_ORDER_URL) { $env:LOADTEST_ORDER_URL } else { 'http://localhost:8083' }),
    [string]$Password = $env:LOADTEST_PASSWORD,
    [string]$ProductUrl = $(if ($env:LOADTEST_PRODUCT_URL) { $env:LOADTEST_PRODUCT_URL } else { 'http://localhost:8084' }),
    [int[]]$ProductIds = @(),
    [ValidateRange(1, 200)][int]$UserCount = 20,
    [ValidateRange(1, 100)][int]$CartRate = 10,
    [ValidateRange(1, 1800)][int]$CartSeconds = 300,
    [ValidateRange(1, 100)][int]$CheckoutRate = 10,
    [ValidateRange(1, 100)][int]$CheckoutRounds = 8,
    [ValidateRange(0, 600)][int]$WarmupSeconds = 15,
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

function Test-Target([string]$Name, [string]$Url) {
    $uri = $null
    if (-not [Uri]::TryCreate($Url, [UriKind]::Absolute, [ref]$uri) -or @('http', 'https') -notcontains $uri.Scheme) {
        Stop-Run "$Name must be an absolute http or https URL."
    }
    if ($uri.UserInfo) { Stop-Run "$Name must not contain credentials." }
    if ($uri.IsLoopback) { return }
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
Test-Target 'AuthUrl' $AuthUrl
Test-Target 'CartUrl' $CartUrl
Test-Target 'OrderUrl' $OrderUrl
Test-Target 'ProductUrl' $ProductUrl

if (-not $Password) {
    $Password = 'Lt1-' + [Guid]::NewGuid().ToString('N')
}
if ($Password.Length -lt 8 -or $Password.Length -gt 72 -or $Password -notmatch '[A-Za-z]' -or $Password -notmatch '[0-9]') {
    Stop-Run 'The password must be 8-72 characters and contain a letter and a digit.'
}

# --- HTTP runner -------------------------------------------------------------------------------------------------
# Compiled, because PowerShell cannot time many requests in flight at once accurately. A call carries its full URL.

$source = @'
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Threading;
using System.Threading.Tasks;

namespace ShopKube.CartLoadTest
{
    public class Call
    {
        public string Kind;
        public string Method;
        public string Url;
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

        public Runner(int timeoutSeconds)
        {
            // No redirects and no proxy: requests must not leave for any host other than the ones checked.
            HttpClientHandler handler = new HttpClientHandler();
            handler.AllowAutoRedirect = false;
            handler.UseProxy = false;
            this.client = new HttpClient(handler);
            this.client.Timeout = TimeSpan.FromSeconds(timeoutSeconds);
            this.client.DefaultRequestHeaders.ExpectContinue = false;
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
                using (HttpRequestMessage request = new HttpRequestMessage(new HttpMethod(call.Method), call.Url))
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

if (-not ('ShopKube.CartLoadTest.Runner' -as [type])) {
    if ($PSVersionTable.PSVersion.Major -lt 6) {
        Add-Type -AssemblyName System.Net.Http
        Add-Type -TypeDefinition $source -ReferencedAssemblies 'System.Net.Http'
    } else {
        Add-Type -TypeDefinition $source
    }
}

$runner = [ShopKube.CartLoadTest.Runner]::new(30)
$runId = [Guid]::NewGuid().ToString('N').Substring(0, 8)
$failures = New-Object System.Collections.Generic.List[string]

# --- Helpers -----------------------------------------------------------------------------------------------------

function New-Call([string]$Kind, [string]$Method, [string]$Url, [string]$Json, [string]$Token) {
    $call = New-Object ShopKube.CartLoadTest.Call
    $call.Kind = $Kind
    $call.Method = $Method
    $call.Url = $Url
    if ($Json) { $call.Json = $Json }
    if ($Token) { $call.Token = $Token }
    return $call
}

function New-CredentialCall([string]$Kind, [string]$Username) {
    $json = @{ username = $Username; password = $Password } | ConvertTo-Json -Compress
    return New-Call $Kind 'POST' ($AuthUrl.TrimEnd('/') + "/auth/$Kind") $json ''
}

function New-CartCall([string]$Kind, [string]$Method, [string]$Path, [string]$Json, [string]$Token) {
    return New-Call $Kind $Method ($CartUrl.TrimEnd('/') + $Path) $Json $Token
}

# Runs one call. Only the status is reported on failure, never the body, which can hold a token.
function Invoke-Once($Call, [int]$Expected) {
    $runner.Concurrently([ShopKube.CartLoadTest.Call[]]@($Call), 1)
    if ($Call.Status -ne $Expected) {
        Stop-Run "Smoke check failed: $($Call.Method) $($Call.Kind) expected $Expected, got $($Call.Status) $($Call.Error)"
    }
    return $Call.Body | ConvertFrom-Json
}

# Records a failure for every call that did not get the expected status; 5xx are named separately.
function Test-Status($Calls, [int]$Expected, [string]$Phase) {
    $bad = @($Calls | Where-Object { $_.Status -ne $Expected })
    if ($bad.Count -eq 0) { return }
    $summary = ($bad | Group-Object Status | ForEach-Object { "$($_.Count) x $($_.Name)" }) -join ', '
    $failures.Add("$Phase`: $($bad.Count) of $(@($Calls).Count) requests did not return $Expected ($summary; 0 = no response)")
    $server = @($bad | Where-Object { $_.Status -ge 500 -or $_.Status -eq 0 })
    if ($server.Count -gt 0) { $failures.Add("$Phase`: $($server.Count) server errors or missing responses (target: none)") }
    $first = @($bad | Where-Object { $_.Error })
    if ($first.Count -gt 0) { Write-Host "  first transport error: $($first[0].Error)" }
}

function Test-Latency($Calls, [string]$Name, [int]$TargetMillis) {
    $times = @($Calls | ForEach-Object { $_.Millis } | Sort-Object)
    $p = @{}
    foreach ($percent in 50, 95, 99) {
        $p[$percent] = $times[[Math]::Max(0, [int][Math]::Ceiling($times.Count * $percent / 100.0) - 1)]
    }
    Write-Host ('  {0,-9} n={1,-5} p50={2:N0} ms  p95={3:N0} ms  p99={4:N0} ms  max={5:N0} ms  (target p95 < {6} ms)' -f `
            $Name, $times.Count, $p[50], $p[95], $p[99], $times[$times.Count - 1], $TargetMillis)
    if ($p[95] -ge $TargetMillis) {
        $failures.Add(('{0}: p95 {1:N0} ms is not under {2} ms' -f $Name, $p[95], $TargetMillis))
    }
}

# A cart request mix per user: add one unit, read twice, remove the product. All answer 200 with the cart.
function New-CartMix([string[]]$Tokens, [int]$Count) {
    $add = (@{ productId = $cartProduct; qty = 1 } | ConvertTo-Json -Compress)
    return [ShopKube.CartLoadTest.Call[]]@(0..($Count - 1) | ForEach-Object {
            $token = $Tokens[[int][Math]::Floor($_ / 4) % $Tokens.Count]
            switch ($_ % 4) {
                0 { New-CartCall 'cart-add' 'POST' '/cart/me/items' $add $token }
                1 { New-CartCall 'cart-get' 'GET' '/cart/me' '' $token }
                2 { New-CartCall 'cart-get' 'GET' '/cart/me' '' $token }
                3 { New-CartCall 'cart-remove' 'DELETE' "/cart/me/items/$cartProduct" '' $token }
            }
        })
}

function Get-Tokens([string[]]$Names) {
    $calls = [ShopKube.CartLoadTest.Call[]]@($Names | ForEach-Object { New-CredentialCall 'login' $_ })
    $runner.Concurrently($calls, 4)
    $bad = @($calls | Where-Object { $_.Status -ne 200 })
    if ($bad.Count -gt 0) { Stop-Run "$($bad.Count) of $($calls.Count) logins failed (first status $($bad[0].Status) $($bad[0].Error))." }
    return [string[]]@($calls | ForEach-Object { ($_.Body | ConvertFrom-Json).token })
}

# --- 0. Stock pre-flight -----------------------------------------------------------------------------------------

Write-Host "Targets: auth $AuthUrl, cart $CartUrl, order $OrderUrl, product $ProductUrl; run id $runId"
$units = $UserCount * $CheckoutRounds
$listing = New-Call 'products' 'GET' ($ProductUrl.TrimEnd('/') + '/products') '' ''
$catalog = @(Invoke-Once $listing 200)
$stock = [ordered]@{}
foreach ($product in $catalog) {
    if ($ProductIds.Count -gt 0 -and $ProductIds -notcontains [int]$product.id) { continue }
    # String keys: an ordered dictionary treats an integer key as a position.
    if ([int]$product.stock -gt 0) { $stock["$($product.id)"] = [int]$product.stock }
}
$available = 0
foreach ($id in $stock.Keys) { $available += $stock[$id] }
if ($available -lt $units) {
    Stop-Run ("Not enough stock: $units one-unit checkouts are planned but the products used have $available units " +
        '(product-service starts with 25+12+8+40+60+18 = 163 across its six products). Redeploy product-service to ' +
        'reset stock, or lower -UserCount or -CheckoutRounds. Nothing was created.')
}
# One product per checkout unit, filled product by product up to each one's real stock. Unit k of a round
# is for user k; round r starts at (r - 1) * UserCount.
$plan = New-Object System.Collections.Generic.List[int]
foreach ($id in $stock.Keys) {
    for ($n = 0; $n -lt $stock[$id] -and $plan.Count -lt $units; $n++) { $plan.Add([int]$id) }
}
$cartProduct = $plan[0]
Write-Host ("Stock: $available units available, $units planned, spread over products " + (($plan | Select-Object -Unique) -join ', '))

# --- 1. Smoke ----------------------------------------------------------------------------------------------------

Write-Host 'Smoke: register, login, cart'
$probe = "lt-$runId-probe"
$null = Invoke-Once (New-CredentialCall 'register' $probe) 201
$probeToken = (Invoke-Once (New-CredentialCall 'login' $probe) 200).token
$cart = Invoke-Once (New-CartCall 'cart-get' 'GET' '/cart/me' '' $probeToken) 200
if ($cart.user -ne $probe) { Stop-Run '/cart/me did not return the cart of the user that logged in.' }
$probeToken = $null

# --- 2. Setup ----------------------------------------------------------------------------------------------------

Write-Host "Setup: registering and logging in $UserCount users"
$users = @(1..$UserCount | ForEach-Object { 'lt-{0}-u{1}' -f $runId, $_ })
$register = [ShopKube.CartLoadTest.Call[]]@($users | ForEach-Object { New-CredentialCall 'register' $_ })
$runner.Concurrently($register, 4)
$bad = @($register | Where-Object { $_.Status -ne 201 })
if ($bad.Count -gt 0) { Stop-Run "$($bad.Count) of $UserCount registrations failed (first status $($bad[0].Status) $($bad[0].Error))." }
$tokens = Get-Tokens $users

# --- 3. Warm-up --------------------------------------------------------------------------------------------------

if ($WarmupSeconds -gt 0) {
    Write-Host "Warm-up: $WarmupSeconds s at $CartRate req/s (not measured)"
    $warm = New-CartMix $tokens ($CartRate * $WarmupSeconds)
    $runner.AtRate($warm, $CartRate)
}

# --- 4. Cart -----------------------------------------------------------------------------------------------------

Write-Host "Cart: $CartRate req/s for $CartSeconds s over $UserCount users"
$cartCalls = New-CartMix $tokens ($CartRate * $CartSeconds)
$runner.AtRate($cartCalls, $CartRate)
Test-Status $cartCalls 200 'cart'
Test-Latency $cartCalls 'cart' 300
Test-Latency @($cartCalls | Where-Object { $_.Kind -eq 'cart-get' }) 'cart-get' 300

# Leave every cart empty so that each checkout round holds exactly one unit.
$clear = [ShopKube.CartLoadTest.Call[]]@($tokens | ForEach-Object { New-CartCall 'cart-clear' 'DELETE' '/cart/me' '' $_ })
$runner.Concurrently($clear, 4)
Test-Status $clear 200 'cart clear'

# --- 5. Checkout -------------------------------------------------------------------------------------------------

# Fresh tokens: the cart phase can take long enough for the first ones to get close to expiry.
$tokens = Get-Tokens $users
Write-Host "Checkout: $units one-unit checkouts, $CheckoutRate req/s ($CheckoutRounds rounds)"
$checkouts = New-Object System.Collections.Generic.List[ShopKube.CartLoadTest.Call]
for ($round = 1; $round -le $CheckoutRounds; $round++) {
    $offset = ($round - 1) * $UserCount
    $adds = [ShopKube.CartLoadTest.Call[]]@(0..($UserCount - 1) | ForEach-Object {
            $addOne = (@{ productId = $plan[$offset + $_]; qty = 1 } | ConvertTo-Json -Compress)
            New-CartCall 'cart-add' 'POST' '/cart/me/items' $addOne $tokens[$_]
        })
    $runner.Concurrently($adds, 4)
    Test-Status $adds 200 "checkout setup, round $round"
    $roundCalls = [ShopKube.CartLoadTest.Call[]]@($tokens | ForEach-Object {
            New-Call 'checkout' 'POST' ($OrderUrl.TrimEnd('/') + '/orders/me/checkout') '' $_
        })
    $runner.AtRate($roundCalls, $CheckoutRate)
    $checkouts.AddRange($roundCalls)
    Write-Host "  round $round / $CheckoutRounds"
}
Test-Status $checkouts 201 'checkout'
Test-Latency $checkouts 'checkout' 1000

# --- Result ------------------------------------------------------------------------------------------------------

if ($UserCount -lt 20 -or $CartRate -lt 10 -or $CartSeconds -lt 300 -or $CheckoutRate -lt 10 -or $units -lt 160) {
    Write-Host 'NOTE: reduced load; this run does not count as TEST-1.'
}
if ($failures.Count -gt 0) {
    Write-Host 'FAIL'
    $failures | ForEach-Object { Write-Host "  - $_" }
    exit 1
}
Write-Host 'PASS'
exit 0
