# Starts minikube, builds the images inside minikube's Docker daemon, deploys, and opens the shop.
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

if ((minikube status --format '{{.Host}}' 2>$null) -ne "Running") {
    minikube start --driver=docker --cpus=2 --memory=4096
}

# Point docker at minikube's daemon so the cluster sees the images without a registry
& minikube -p minikube docker-env --shell powershell | Invoke-Expression

foreach ($svc in "product-service", "cart-service", "order-service", "frontend") {
    # Multi-stage builds: Maven compiles the Spring Boot services and npm builds Angular inside Docker
    Write-Host "Building shopkube/${svc}:1.0" -ForegroundColor Cyan
    docker build -t "shopkube/${svc}:1.0" "./$svc"
    if ($LASTEXITCODE) { throw "build failed for $svc" }
}

kubectl apply -f k8s/shopkube.yaml
kubectl -n shopkube rollout restart deployment
kubectl -n shopkube rollout status deployment --timeout=300s
kubectl -n shopkube get pods,svc

Write-Host "`nOpening the shop (keep this window open on the Docker driver)..." -ForegroundColor Green
minikube service frontend -n shopkube
