Verdict: FAIL

# Verification: REQ-004 (KAN-13)

Branch `sdlc/REQ-004` at `618dadf`. Scope: the Done-when items in `specs/REQ-004.md`. Nothing ran against a live stack: minikube, CI on `main` and nested PowerShell are not available here, so those items are "not verifiable" and are not counted as FAIL. Static checks read the files named in the task.

## Checks (steps 1-7)

| Check | How (command) | Expected | Actual | Result |
| --- | --- | --- | --- | --- |
| 1. Install and build | n/a: no product code changed (handover: 0 code files) | n/a | Test, build, typecheck, audit passed at `618dadf` in checks.md | n/a |
| 2a. Migrations | n/a: none (handover: Migrations none) | n/a | n/a | n/a |
| 2b. New settings documented | Grep `JWT_SECRET` in `{cart,order}-service/.env.example` | Documented, no real value | Present, empty (required, no default) in cart and order | PASS |
| 2c. No real secret in repo | Grep `[a-f0-9]{48}\|eyJ...\|requirepass` over repo (excl. `.claude`, `target`, `node_modules`) | No deployment value | Only `k8s/shopkube.yaml:26` (the `requirepass` template, no value) and test fixture `S3cretQaValue` in `auth-service/src/test/.../QaBlackBoxTest.java:200` (test literal, not a deployed value) | PASS |
| 3. Run it (`sdlc env up dev-verify`) | not run: no minikube here; `sdlc env up` targets the cluster | Pods ready | n/a | Not verifiable |
| 4. Contract | Read `cart-service/.../CartController.java`, `order-service/.../OrderController.java`, `product-service/.../ProductController.java` vs e2e routes in `ci-cd.yml` | e2e paths exist with the methods used | `/cart/me` GET/POST/DELETE, `/cart/me/items/{id}`, `/orders/me` GET, `/orders/me/checkout` POST, `/products/{id}/reserve` POST all mapped. No REQ-004 design pack, so n/a for api.md | PASS (static) |
| 5. Developer testing per AC | Live requests | Each AC exercised | Not run (no running app). Static traces in the Done-when table below | Not verifiable |
| 6. Frontend smoke | n/a: no frontend change; no login UI until REQ-003 (README:72) | n/a | n/a | n/a |
| 7. Integration points | Read manifest env values: `REDIS_HOST=redis`, `PRODUCT_SERVICE_URL`, `CART_SERVICE_URL` vs Service names | Names resolve to Services | Match Services `redis`, `product-service`, `cart-service` | PASS (static) |

## Done-when items (specs/REQ-004.md)

| # | Done when | How (command) | Expected | Actual | Result |
| --- | --- | --- | --- | --- | --- |
| DW-1 | cart and order take JWT_SECRET from `auth-secrets` | Read `k8s/shopkube.yaml` 129-130, 202-203 | secretKeyRef to `auth-secrets/JWT_SECRET` | Present in both | PASS |
| DW-2 | check-manifest checks both and passes | Read `k8s/check-manifest.ps1` 62-63; trace `$jwtRef` regex against the YAML | PASS lines printed | Regex matches both blocks on a static trace. Script not run (nested PowerShell) | Not verifiable (static trace passes) |
| DW-3 | e2e registers, logs in, then add-to-cart, checkout and stock check with the token | Read `ci-cd.yml` 144-205 | Stock check sends the token | Register, login, `/me`, add-to-cart (172-174), checkout (202) use the token. Stock check at 203 and 239 is `expect 200 '.stock == 23' "$shop/products/1"` with no `-H @-` | FAIL |
| DW-4 | e2e asserts 401 without a token on cart and order | Read `ci-cd.yml` 214-219 | 401 on `cart/me`, `orders/me/checkout`, `orders/me` and tampered or alg=none tokens | Present | PASS (static) |
| DW-5 | deploy.ps1 brings up all services, every rollout completes | Read `deploy.ps1` 38-50 | Images built, apply, rollout complete | Five images built with exit check; rollout status with exit check. `kubectl apply` (line 47) has no exit check | Not verifiable (minikube); see P2 |
| DW-6 | README and runbook show cart and order use JWT_SECRET | Read `README.md` 30, 37; `docs/runbooks/auth-service.md` 14 | Listed as readers | Listed | PASS |
| DW-7 | No secret values in repo or workflow logs | Grep (see 2c); read `ci-cd.yml` masks 81-83, 120-123, 148, 160, 213, 225, 251-252 and scan 242-292 | No values in repo; log scan in CI | Repo clean. Log scan and masking exist; CI log not checked | PASS (repo); logs not verifiable |
| DW-8 | Existing tests pass | Evidence: `docs/dev/REQ-004/checks.md` (test passed at `618dadf`) | Pass | Pass per checks.md. Not re-run here | PASS (evidence) |
| DW-9 | CI pipeline green on `main` | Needs a run on `main` | Green | Not available here | Not verifiable |

## Problems found

- **P1 (DW-3, AC-2): stock check is not run with the token.** `.github/workflows/ci-cd.yml:203` and `:239` call `GET /api/products/1` without `Authorization`. The step passes, so CI stays green and the gap is invisible there. Reproduce: `Grep "stock == 23" .github/workflows/ci-cd.yml`, no `-H @-` on those lines. Fix: `bearer "$token" | expect 200 '.stock == 23' -H @- "$shop/products/1"` at 203, or amend the Done-when item to say the stock check is public. The T1 review (`.sdlc/reviews/REQ-004-T1.md:9`) marked this as met, which is wrong.
- **P2 (DW-5, AC-1): `deploy.ps1` ignores a failed apply.** Line 47 runs `kubectl apply -f k8s/shopkube.yaml` with no `$LASTEXITCODE` check, so a rejected manifest can go on to `rollout status` on the old pods, which may pass. Reproduce on minikube: put an invalid field in a copy of `k8s/shopkube.yaml`, run `deploy.ps1`, and see that the script continues. Fix: `if ($LASTEXITCODE) { throw "apply failed" }` after line 47. Not verified live.

## Not verifiable here

- Live deploy and every rollout on minikube (AC-1, DW-5).
- CI green on `main`, and the log scan (AC-2, AC-3, DW-7, DW-9).
- `check-manifest.ps1` run (DW-2). The static trace passes.
