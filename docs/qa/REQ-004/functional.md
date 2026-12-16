Verdict: PARTIAL

<!-- Format: short. Keep this document under 400 words. -->

# Functional, integration and regression testing: REQ-004 KAN-13: Deploy auth-service to Kubernetes and update CI/CD e2e test

## Environment
- Build: branch `sdlc/REQ-004` at `4520e84`. Static black-box review only: no `sdlc env`, no cluster calls, no port 8101 (per instruction).
- Not run: `k8s/check-manifest.ps1`. The Bash tool refused the command `powershell -ExecutionPolicy Bypass -File k8s/check-manifest.ps1`, so I traced its regexes against `k8s/shopkube.yaml` by hand.

## Functional (spec "Done when"; the spec has no AC-n, so I use the item order)
| ID | Scenario | Steps | Expected | Actual | Result |
| --- | --- | --- | --- | --- | --- |
| D1 | cart and order read JWT_SECRET from `auth-secrets` | Read `shopkube.yaml` 129-130, 202-203 | secretKeyRef `auth-secrets/JWT_SECRET` | Both present, no literal values | PASS |
| D2 | check-manifest checks both and passes | Read `check-manifest.ps1` 59-63, 78-82 | PASS lines for both | `$jwtRef` matches cart and order; holder lists match the YAML (auth, cart, order, product) | Static pass; not run |
| D3 | e2e registers, logs in, then add-to-cart, checkout and stock check with the token | Read `ci-cd.yml` 144-205 | Token on every call | Register, login, /me, add-to-cart 172-174, checkout 202, stock 203 and 239 all send the token | PASS (static) |
| D4 | 401 without a token on cart and order | `ci-cd.yml` 214-219 | 401 | GET cart/me, POST checkout, GET orders/me, old `cart/{user}`; tampered and alg=none tokens | PASS (static) |
| D5 | deploy.ps1 brings up all services, every rollout completes | Read `deploy.ps1` | Secrets preflight, five image builds, exit-checked apply and rollout status | As expected. `rollout restart` (49) has no exit check; low risk | Not verified live |
| D6 | README and runbook list cart and order as JWT_SECRET readers | `README.md` 30, 37; runbook 14, 121 | Listed | Listed | PASS |
| D7 | No secrets in repo or logs | Grep `ci-cd.yml`: masks on every generated value, no `set -x`, a log-scan step | Clean | Clean in files; CI log not read | PASS (repo); logs not verified |
| D8 | Existing tests pass | `checks.md` at `a01ffcd` | Pass | test, build, typecheck and audit passed. I did not re-run them | PASS (evidence) |
| D9 | CI green on main | n/a | Green | No run available | Not verified |

Original Jira ACs, static:
- Local deploy: `deploy.ps1` builds auth-service (line 38) and applies the manifest.
- Gateway: `frontend/nginx.conf` 54 routes `/api/auth/` to `auth-service:8080`.
- GHCR: matrix includes `auth-service` (line 316).
- Secrets: created by the runbook and CI, none in git.

## Error states
| Condition | How triggered | Expected | Actual | Result |
| --- | --- | --- | --- | --- |
| Missing Secret or key | `deploy.ps1` preflight 12-36 | Throws naming the Secret and the runbook | Matches | PASS (static) |
| Failed apply | `deploy.ps1` 48 | Throws | Matches | PASS (static) |
| Failed rollout | `deploy.ps1` 51 | Throws | Matches | PASS (static) |
| Token mismatch or missing | e2e 214-219 | 401 `{"error":"Unauthorized"}` | Asserted | PASS (static) |

## Integration
| Interaction | Check | Result |
| --- | --- | --- |
| Gateway to services | `nginx.conf` routes products, cart, orders and auth to the service names in the manifest | PASS (static) |
| Shared signing key | The same Secret key is used by 4 Deployments; check-manifest enforces the holder list | PASS (static) |
| Live deploy and e2e | Not run | Not verified |

## Regression
| Covers | How | Result |
| --- | --- | --- |
| REQ-001 auth-service manifest, probes, route | Read manifest and `nginx.conf` | PASS (static) |
| Full Maven suite | Evidence from `checks.md`; not re-run | PASS (evidence) |
| Added tests | None: `ShoppingE2eWiringTest` already pins the e2e wiring | n/a |

## Defects
- None recorded.
- Could not be verified live: D2 (script not run), D5 (needs minikube; the shared namespace was off limits), D7 logs and D9 (need CI).
- Observation: the spec has no AC-n ids, so the RTM shows 0/0.
