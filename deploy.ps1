# Starts minikube, builds the images inside minikube, deploys, and opens the shop.
Set-Location $PSScriptRoot

$hostState = & minikube status --format '{{.Host}}' 2>&1 | Out-String
if ($hostState -notmatch 'Running') {
    minikube start --driver=docker --cpus=2 --memory=4096
    if ($LASTEXITCODE) { throw "minikube start failed" }
}

# Preflight (REL-1): the manifests read these Secrets, which are never stored in git.
# Only existence is checked; values are never read into the script or printed.
$requiredSecrets = [ordered]@{
    "redis-auth"   = "REDIS_PASSWORD"
    "auth-secrets" = "JWT_SECRET"
    "service-credentials" = "RESERVE_SERVICE_TOKEN"
}
$runbook = "docs/runbooks/auth-service.md"
foreach ($name in $requiredSecrets.Keys) {
    $key = $requiredSecrets[$name]

    # The template prints "ok" only when the key exists, never the value itself.
    $result = & kubectl -n shopkube get secret $name -o go-template="{{if .data.$key}}ok{{end}}" 2>&1
    $failed = $LASTEXITCODE
    # Keep stderr apart, so a kubectl warning is not mistaken for a missing key.
    $errors = @($result | Where-Object { $_ -is [System.Management.Automation.ErrorRecord] }) -join "`n"
    $found = @($result | Where-Object { $_ -isnot [System.Management.Automation.ErrorRecord] }) -join ""
    if ($failed) {
        if ($errors -match 'NotFound') {
            throw "Secret '$name' is missing in namespace shopkube. Create it (see 'Create the Secrets' in $runbook), then re-run."
        }
        throw "Could not check Secret '$name' (cluster unreachable or no permission?): $errors"
    }
    if ($found -ne 'ok') {
        throw "Secret '$name' has no key '$key'. Recreate it (see 'Change or rotate a Secret' in $runbook), then re-run."
    }
}

foreach ($svc in "product-service", "cart-service", "order-service", "auth-service", "frontend") {
    # Builds inside minikube, so the cluster sees the images without a registry
    # (works with both the docker and containerd runtimes, same as the CI pipeline).
    # Multi-stage builds: Maven compiles the Spring Boot services and npm builds Angular.
    Write-Host "Building shopkube/${svc}:1.0" -ForegroundColor Cyan
    minikube image build -t "shopkube/${svc}:1.0" "./$svc"
    if ($LASTEXITCODE) { throw "build failed for $svc" }
}

kubectl apply -f k8s/shopkube.yaml
if ($LASTEXITCODE) { throw "kubectl apply failed" }
kubectl -n shopkube rollout restart deployment
kubectl -n shopkube rollout status deployment --timeout=300s
if ($LASTEXITCODE) { throw "rollout did not finish" }
kubectl -n shopkube get pods,svc

Write-Host "`nOpening the shop (keep this window open on the Docker driver)..." -ForegroundColor Green
minikube service frontend -n shopkube
