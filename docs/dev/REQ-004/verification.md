Verdict: PASS

# Verification round 2: REQ-004 (KAN-13)

Branch `sdlc/REQ-004` at `7f4dd15` (= HEAD). Scope: every Done-when item in `specs/REQ-004.md`, by reading `k8s/shopkube.yaml`, `k8s/check-manifest.ps1`, `.github/workflows/ci-cd.yml`, `deploy.ps1`, `README.md`, `docs/runbooks/auth-service.md`. Round 1 (FAIL) problems P1 and P2 are closed by T2 and T3. Live minikube, CI on `main` and nested PowerShell were not available: those items are "not verifiable", not FAIL. Result: 0 of 3 ACs verified end to end (live); all 3 have passing static checks.

## Checks (steps 1-7)

| Check | How (command) | Expected | Actual | Result |
| --- | --- | --- | --- | --- |
| 1. Install and build | n/a: static round; evidence from checks.md | Pass at HEAD | Test, build, typecheck, audit passed at `7f4dd15` | PASS (evidence) |
| 2a. Migrations | n/a: none (handover: Migrations none) | n/a | n/a | n/a |
| 2b. New settings documented | n/a: no setting added in T2 or T3 (workflow, one test, deploy.ps1) | n/a | Round 1 PASS carried over | n/a |
| 2c. No real secret in repo | Grep for JWT header shape, 64-hex, `JWT_SECRET`/`REDIS_PASSWORD`/`RESERVE_SERVICE_TOKEN` assignments over repo | No deployed value | Only placeholders (`New-RandomHex`, `<generate-48-random-bytes>`), documented JWT header examples, test literals (`test-signing-key-value`, `it-redis-pass-0123456789`, `S3cretQaValue`) | PASS |
| 3. Run it (`sdlc env up dev-verify`) | not run: no minikube here | Pods ready | n/a | Not verifiable |
| 4. Contract | n/a: no REQ-004 design pack; no controller changed since round 1 | n/a | n/a | n/a |
| 5. Developer testing per AC | n/a: no running app | Real requests | Static traces in the Done-when table | Not verifiable |
| 6. Frontend smoke | n/a: no frontend change | n/a | n/a | n/a |
| 7. Integration points | n/a: no running stack; manifest service names unchanged since round 1 | Names resolve | Round 1 PASS (static) carried over | n/a |

## Done-when items (specs/REQ-004.md)

| # | Done when | How (command) | Expected | Actual | Result |
| --- | --- | --- | --- | --- | --- |
| DW-1 | cart and order take JWT_SECRET from `auth-secrets` | Read `k8s/shopkube.yaml` 129-130 (cart), 202-203 (order) | secretKeyRef `auth-secrets/JWT_SECRET` | Both present | PASS |
| DW-2 | check-manifest checks both and passes | Read `k8s/check-manifest.ps1` 61-63; trace `$jwtRef` against the YAML | PASS lines for both | `$jwtRef` (line 61) matches cart and order blocks on a static trace. Script not run (nested PowerShell) | Not verifiable (static trace passes) |
| DW-3 | e2e registers, logs in, then add-to-cart, checkout and stock check with the token | Read `ci-cd.yml` 144-239 | Every authenticated call sends the token | Register 144, login 146, `/me` 149, add-to-cart 172-174, checkout 202 use `bearer`. Stock check 203 and 239 now `bearer "$token" \| expect 200 '.stock == 23' -H @- "$shop/products/1"`. Pinned by `ShoppingE2eWiringTest.java:33`. `/api/products` is a public route, so the token proves status and body only; the spec wording is satisfied | PASS (static) |
| DW-4 | e2e asserts 401 without a token on cart and order | Read `ci-cd.yml` 214-219 | 401 without token and for tampered or alg=none tokens | 401 on GET `cart/me` (214), POST `orders/me/checkout` (215), GET `orders/me` (216), old `cart/{user}` (217); tampered (218) and alg=none (219). See O1 | PASS (static) |
| DW-5 | deploy.ps1 brings up all services, every rollout completes | Read `deploy.ps1` 38-51 | Five images built, apply checked, rollout checked | Images with exit check (44). Apply now has exit check (48, T3). Restart (49) has no exit check; `rollout status` with exit check (51). See O2 | Not verifiable (minikube); static pass |
| DW-6 | README and runbook show cart and order use JWT_SECRET | Read `README.md` 30, 37; `docs/runbooks/auth-service.md` 14, 121 | Listed as readers | Listed. Linked `docs/runbooks/cart-order-jwt.md` exists | PASS |
| DW-7 | No secret values in repo or workflow logs | Grep (see 2c); read `ci-cd.yml` masks 81-83, 120-123, 148, 160, 213, 225, 251-252; scan 242-292; no `set -x` | No values in repo; log scan in CI | Repo clean. Masks and scan present. CI log not read | PASS (repo); logs not verifiable |
| DW-8 | Existing tests pass | Evidence: `docs/dev/REQ-004/checks.md` (passed at `7f4dd15`) | Pass | Pass per checks.md; not re-run here | PASS (evidence) |
| DW-9 | CI pipeline green on `main` | Needs a run on `main` | Green | Not available here | Not verifiable |

## Problems found

No blocking problems. Round 1 problems closed:

- **P1 (DW-3, AC-2): closed.** `ci-cd.yml:203` and `:239` send the token (T2).
- **P2 (DW-5, AC-1): closed.** `deploy.ps1:47-48` checks the `kubectl apply` exit code (T3).

## Observations (not failures)

- **O1 (DW-4, AC-2):** POST `/api/cart/me/items` without a token is not asserted directly. The same 401 filter covers it, so a miss is unlikely. Reproduce: `curl -s -o /dev/null -w '%{http_code}' -X POST -H 'Content-Type: application/json' -d '{"productId":1,"qty":1}' http://localhost:8081/api/cart/me/items` should print 401.
- **O2 (DW-5, AC-1):** `deploy.ps1:49` `kubectl rollout restart deployment` has no exit check. `rollout status` (51) still fails on a broken rollout, so the risk is low.
- **O3:** Branch: `git rev-list --count HEAD..origin/main` is 0 on the local ref (not fetched here). The spec Decisions item about merging `origin/main` is satisfied locally.

## Not verifiable here

- Live deploy and every rollout on minikube (AC-1, DW-5) and `check-manifest.ps1` run (DW-2).
- CI green on `main`, and the CI log scan (AC-2, AC-3, DW-7, DW-9).
