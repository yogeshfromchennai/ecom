# API reference: auth-service

Reference: `docs/api/openapi.yaml` (hand-written; auth-service does not generate OpenAPI). Updated 2026-12-14 for REQ-001.
Update it in the same change as any endpoint, status or message change (`docs/standards/api.md`).

## Endpoints (through nginx, `/api/auth`)

| Method | Path | Auth | Purpose | Success |
| --- | --- | --- | --- | --- |
| POST | `/api/auth/register` | none | Create a CUSTOMER account | 201 |
| POST | `/api/auth/login` | none | Get a JWT (1 hour) | 200 |
| GET | `/api/auth/me` | Bearer JWT | Current user from the token | 200 |

Cluster-internal only, not routed by nginx: `/actuator/health/liveness`, `/actuator/health/readiness`, `/actuator/metrics/**`.

## Try it (minikube, PowerShell)

```powershell
kubectl -n shopkube port-forward svc/frontend 8081:80   # keep this window open
$base = 'http://localhost:8081/api/auth'
$body = '{"username":"alice","password":"Passw0rdX"}'
Invoke-RestMethod "$base/register" -Method Post -ContentType 'application/json' -Body $body   # 201; 409 on a repeat
$login = Invoke-RestMethod "$base/login" -Method Post -ContentType 'application/json' -Body $body
Invoke-RestMethod "$base/me" -Headers @{ Authorization = "Bearer $($login.token)" }          # roles: CUSTOMER
```

Errors are `{"error": "<message>"}`. Branch on the status code; the message text is for people.

## Differences from the design (`docs/design/REQ-001/api.md`)

| Area | Design | As built | Note |
| --- | --- | --- | --- |
| Endpoints, statuses, error texts | as in design | as in design | No behavioural difference found |
| Actuator exposure | health only (OPS-5) | health and metrics (REL-7) | Cluster-internal; nginx does not route `/actuator`. Plan: `docs/plan/REQ-001/README.md` |
| Admin username on register | not stated (SEC-3 adds 409) | 409 even before the seed | Intended (SEC-3); recorded here so QA does not treat it as a bug |
| Spring Boot | 3.3.5 | 3.3.13 | Not an API change; see `docs/architecture/overview.md` |

## Not part of this contract

- Token enforcement in other services (REQ-002).
- Refresh, logout, revocation, password reset and admin endpoints (out of scope, spec section 2).
