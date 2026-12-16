Verdict: N/A: the spec sets no performance NFR; static review only, no load run (brief forbids `sdlc env up`, load and changes to shared namespace shopkube)

<!-- Format: short. Keep this document under 400 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

# Performance testing: REQ-004 KAN-13: Deploy auth-service to Kubernetes and update CI/CD e2e test

<!-- Written by the qa-performance-tester, alone on the machine so the numbers are not disturbed. -->

## Setup
- Build and how it was started: n/a: no run. Static read of `k8s/shopkube.yaml`, `deploy.ps1`, `.github/workflows/ci-cd.yml` at `a01ffcd`.
- Data volume: n/a: no load, no seed.
- Tool: n/a: static review. Read-only `kubectl get pods` refused by the permission system (not retried).

## Results
| NFR target | Scenario | Load | p50 | p95 | p99 | Errors | Result |
| --- | --- | --- | --- | --- | --- | --- | --- |
| none in spec | n/a: spec sets no performance NFR | n/a | n/a | n/a | n/a | n/a | N/A |

## Resource usage
| Load | CPU peak / steady | Memory peak / steady | Connections | Result |
| --- | --- | --- | --- | --- |
| n/a: no load | n/a: limits only | n/a: limits only | n/a | Static limits below |

Static (requests / limits): Spring pods 100m CPU, 256Mi request, 512Mi memory limit, no CPU limit; frontend 20m / 128Mi; redis 50m / 128Mi. Totals on paper: about 590m CPU and 1.4Gi memory requested, 2.9Gi memory limit, against minikube 2 CPU / 4096 MB (`deploy.ps1:6`) and CI 2 CPU / 6000m (`ci-cd.yml:59-60`). Fits on paper only.

## Scalability and stability
n/a: no load, no soak. Static risks to check in a live run:
- No `startupProbe`. Spring liveness starts at 60s (`shopkube.yaml` 132, 172, 207). Five JVMs starting at once on 2 CPUs may be restarted before they are up.
- JVM heap is not set; default is about 25% of the 512Mi limit. Untested under load.
- Login cost depends on `BCRYPT_COST=10` (line 161). Latency not measured.
- Fixed sleeps after backgrounded `port-forward`: `ci-cd.yml` 103, 112 (`sleep 5`) and 230 (`sleep 3`), with no readiness wait. Under `set -e`, a slow forward fails the job. Flake risk, not confirmed.
- `kubectl rollout status deployment` has no resource name (`deploy.ps1:50`, `ci-cd.yml:98`). Not confirmed against kubectl; needs a live check.
- `rollout restart` (`deploy.ps1:49`) has no exit check; already noted as O2 in `docs/dev/REQ-004/verification.md`.
- No `timeout-minutes` on CI jobs; GitHub default applies.

## Defects
- None recorded. No confirmed performance defect from static review.
