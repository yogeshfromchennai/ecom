# Starts minikube, builds the images inside minikube, deploys, and opens the shop.
Set-Location $PSScriptRoot

$hostState = & minikube status --format '{{.Host}}' 2>&1 | Out-String
if ($hostState -notmatch 'Running') {
    minikube start --driver=docker --cpus=2 --memory=4096
    if ($LASTEXITCODE) { throw "minikube start failed" }
}

foreach ($svc in "product-service", "cart-service", "order-service", "frontend") {
    # Builds inside minikube, so the cluster sees the images without a registry
    # (works with both the docker and containerd runtimes, same as the CI pipeline).
    # Multi-stage builds: Maven compiles the Spring Boot services and npm builds Angular.
    Write-Host "Building shopkube/${svc}:1.0" -ForegroundColor Cyan
    minikube image build -t "shopkube/${svc}:1.0" "./$svc"
    if ($LASTEXITCODE) { throw "build failed for $svc" }
}

kubectl apply -f k8s/shopkube.yaml
kubectl -n shopkube rollout restart deployment
kubectl -n shopkube rollout status deployment --timeout=300s
if ($LASTEXITCODE) { throw "rollout did not finish" }
kubectl -n shopkube get pods,svc

Write-Host "`nOpening the shop (keep this window open on the Docker driver)..." -ForegroundColor Green
minikube service frontend -n shopkube
