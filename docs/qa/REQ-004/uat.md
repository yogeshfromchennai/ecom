Verdict: PARTIAL

<!-- Format: short. Keep this document under 400 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

# User acceptance testing: REQ-004 KAN-13: Deploy auth-service to Kubernetes and update CI/CD e2e test

<!-- Written by the qa-uat-tester acting as the business user. The human who approves the QA gate makes the
acceptance decision; this report is the evidence. -->

Basis: specs/REQ-004.md has no UAT scenario section, so scenarios come from AC-1 to AC-3 and the Done-when list. Static review only: no live cluster, no CI run.

## Scenarios
| Scenario | As (role) | Steps | Expected business outcome | Actual | Result |
| --- | --- | --- | --- | --- | --- |
| S1 Deploy whole app with auth (AC-1) | Repo owner (operator) | Create Secrets, run `deploy.ps1` on minikube | Shop opens; every rollout completes | Static: preflight checks 3 Secrets (deploy.ps1:12-36); 5 images built; apply and rollout exit-checked (47-51). Not run live | Not verifiable (static PASS) |
| S2 Create Secrets locally, not in git | Repo owner | Follow "Create the Secrets" | Clear steps; no value in git; missing Secret gives a named error | docs/runbooks/auth-service.md:20-72 and cart-order-jwt.md "Secrets"; deploy.ps1:29 names the Secret and runbook | PASS (static) |
| S3 Cart and order get the signing key only | Repo owner | Read manifest | JWT_SECRET from auth-secrets; no admin keys | k8s/shopkube.yaml:129-130 (cart); 202-205 (order: JWT_SECRET, service-credentials) | PASS (static) |
| S4 Docs say who reads JWT_SECRET | Repo owner | Read README and runbook | Services listed | README.md:30,37; auth-service.md:14 | PASS (static) |
| S5 CI green on main with authenticated e2e (AC-2) | CI maintainer | Open the run on main | Green | No CI access. Flow in ci-cd.yml:144-239 matches the spec | Not verifiable |
| S6 Shopper registers, logs in, shops with token, 401 without | Shopper via /api gateway | Run e2e steps | Cart, checkout and stock work with token; 401 without | ci-cd.yml:144-219; frontend/nginx.conf:54 (/api/auth/) | Not verifiable (static PASS) |
| S7 No secret in logs (AC-3) | Repo owner | Read CI log | Scan clean; no value printed | Masks and scan step (ci-cd.yml:242-292) present; log not read | Not verifiable (static PASS) |

Blocked: live `kubectl -n shopkube get pods,svc,secrets` was refused (Bash permission denied). Not retried. `sdlc env up` not run (per constraints).

## Business objectives
Spec has no success metrics section. Proxies for the problem "CI and minikube run the whole app with auth":

| Metric | Measurable? | How |
| --- | --- | --- |
| Local deploy works | Yes | `deploy.ps1` exit code (line 51) and `kubectl -n shopkube get pods` after the run |
| CI e2e passes on main | Yes | Pass/fail of the e2e job per run in GitHub Actions history |
| No secret in logs | Yes | Result of "Scan service logs" step per CI run |
| Shopper can shop with auth | Partly | Only via the e2e job; no production or usage metric exists |

## Defects
- None recorded. No defect confirmed; the points below are questions or observations.

## Open points
- Spec lacks UAT scenarios and success metrics. Product owner should add them or accept the proxies above.
- verification.md O2: `kubectl rollout restart deployment` (deploy.ps1:49) has no name and no exit check. I could not confirm kubectl's handling of a nameless call. If it errors, line 51 would fail every deploy. Confirm on the first live run.
- e2e stock check expects 23 (ci-cd.yml:203, 239), which holds only on a fresh cluster. Fine in CI.
- Spec Decisions say the branch is behind origin/main (PR #19); the verification and checks files cite different commits (7f4dd15, a01ffcd). This UAT read the working tree at 4520e84.
