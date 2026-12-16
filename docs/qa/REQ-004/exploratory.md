Verdict: PARTIAL

<!-- Format: short. Keep this document under 400 words. -->

# Exploratory and compatibility testing: REQ-004 KAN-13: Deploy auth-service to Kubernetes and update CI/CD e2e test

Static only. Shell was refused (even read-only `kubectl` and `check-manifest.ps1`), and `sdlc env` was barred. Nothing ran live. The spec has no AC-n ids (Done-when items only); `docs/rtm/REQ-004.md` shows 0/0 ACs.

## Charters
| Charter | What was tried | Found |
| --- | --- | --- |
| deploy.ps1 re-runs and missing Secret, with trace of each branch | Read preflight (lines 12-36): missing Secret, missing key, empty value, cluster unreachable | Messages are right and values are never printed. Empty value reports "no key" (cosmetic). Re-run restarts all pods, so product stock and in-memory orders reset each time (e2e `stock == 23` assumes that). Namespace must exist first: documented |
| Windows quoting, with PS 5.1 and 7 argument rules | go-template arg, `ConvertTo-Json \| kubectl create -f -`, `Select-String '$2a$'`, `kubectl cp` | No break found. `<admin-username-in-lower-case>` in runbook line 130 is a placeholder that PowerShell reads as redirection if pasted. Caller `$ErrorActionPreference='Stop'` would turn a kubectl error into a NativeCommandError before the friendly message |
| Wrong cluster, with context and ordering | deploy.ps1 start-up and apply | **D1**: no context pin (low) |
| Manifest and check-manifest.ps1, with regex mutation reasoning | `$jwtRef` vs cart/order blocks, CRLF, `Get-Doc` name match, holder checks | Both JWT refs match. `optional: true` or a changed key would fail the check (good). Holder checks also count comments that name a Secret (false pass, low). Script not run |
| CI e2e, with race and leak reasoning | Port-forward `sleep 5/3`, `curl -H @-`, jq precedence, 401 set, log scan | Sleep-based waits can flake. Scan regex `[Bb]earer [A-Za-z0-9._-]{10,}` would flag any log line like "Bearer authentication ...". nginx access log omits the URI, so user names in probe paths do not leak. Token never on argv. 401 covers GET cart, POST checkout, GET orders, tampered, alg=none; POST `cart/me/items` without a token not asserted (O1) |
| Docs accuracy, with cross-check against manifest | README 30/37, runbook 11-14, 121, 153 | Readers match the manifest (auth, cart, order, product; redis-auth to redis, auth, cart). R1 advice to restart readers is safe, though kubelet retries by itself |

## Compatibility
| Target | Check | Result |
| --- | --- | --- |
| PowerShell 5.1 and 7 (deploy.ps1, runbook) | Static read | No incompatibility found; not run |
| `pwsh` on ubuntu-latest (check-manifest) | CRLF, `$PSScriptRoot`, regex | OK by reading |
| curl 7.55+ (`-H @-`), GNU `base64 -w0` on runner | Read | OK on ubuntu-latest |
| minikube docker driver | Not run | Not verifiable |

## Defects
- D1 (low): deploy.ps1 does not pin the kubectl context.
- Not verified live: AC-1 deploy, CI on `main`, check-manifest run.
