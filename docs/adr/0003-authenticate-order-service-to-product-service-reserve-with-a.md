# ADR-0003: Authenticate order-service to product-service reserve with a dedicated service credential

Status: accepted (2026-12-14 11:31, yogeshfromchennai) · Date: 2026-12-14 · Work item: REQ-002
<!-- Status: proposed → accepted (set by Agentic SDLC when the design gate is approved) → superseded by ADR-nnnn -->

## Context
- `POST /products/{id}/reserve` (`product-service/.../ProductController.java`) is open today; anyone can drain stock.
- REQ-002 BR-4 and AC-12: no shopper token (`CUSTOMER` or `ADMIN`) may reserve, through nginx or directly; only order-service may. AC-13: a rejected service credential gives the shopper 502.
- Spec abuse cases: service identity must never rest on `sub` or on a token a user can obtain; any `JWT_SECRET` holder can mint tokens (R2).
- ADR-0001: one HS256 key (`JWT_SECRET`) shared by auth, cart, order and (with REQ-002) product. Plain HTTP in-cluster; minikube's CNI may not enforce NetworkPolicy. No TLS, no service mesh.

## Decision drivers
- Not mintable or obtainable by users, auth-service or cart-service.
- Works the same in MockMvc tests, local runs and minikube.
- Smallest change; no new runtime dependency on auth-service or the Kubernetes API per request.

## Options considered
### Option 1: Dedicated opaque service credential
A random 32+ byte value in a new Secret `service-credentials` (key `RESERVE_SERVICE_TOKEN`), mounted only into order-service and product-service. order-service sends it in header `X-Service-Token`; product-service compares it in constant time and grants authority `SERVICE_RESERVE`, the only authority reserve accepts.
- Pros: separate from `JWT_SECRET`, so auth, cart and user tokens cannot produce it; tiny code; easy to test; rotation touches two pods only.
- Cons: static, no expiry; replayable if sniffed on plain HTTP; rotation is manual (brief checkout failures).

### Option 2: Short-lived service JWT signed with a separate key
order-service mints an HS256 JWT (`sub=order-service`, `scope=stock:reserve`, 5 min `exp`) with `SERVICE_JWT_SECRET`; product-service verifies it with a second decoder.
- Pros: a captured token expires; claims are extensible.
- Cons: same key exposure as Option 1 (key in both pods); a second decoder and signer to get right; token-confusion risk if the two decoders are mixed up.

### Option 3: Kubernetes projected ServiceAccount token + TokenReview
order-service sends its projected SA token (audience `product-service`); product-service calls the TokenReview API and checks the SA name.
- Pros: no shared secret; auto-rotated; identity bound to the pod.
- Cons: RBAC for TokenReview; a call to the API server (cache needed); does not work in local runs or MockMvc without a fake; new pattern for a one-team demo.

Rejected outright: a service token signed with `JWT_SECRET` (cart-service, or any key holder, could mint it; breaks the abuse case) and a reserved username such as `order-service` (rests on `sub`).

## Decision
We will authenticate order-service to product-service's reserve endpoint with a dedicated opaque credential (Option 1), held only in Secret `service-credentials`, sent as `X-Service-Token`, compared in constant time, and checked at startup like `JWT_SECRET` (32+ bytes, no placeholder).
- On reserve, order-service sends only `X-Service-Token`, never the shopper's `Authorization`.
- product-service also verifies user JWTs (ADR-0004). A valid user token on reserve gets 403. A missing or wrong credential with no valid token gets 401 (AC-12, AC-4).
- The header value is never logged or echoed. `frontend/nginx.conf` strips `X-Service-Token` on `/api/products` (REQ-002 SEC-6), so a leaked value cannot be used through the NodePort.

## Consequences
- Easier: reserve is closed to shoppers and to every `JWT_SECRET` holder except order-service and product-service.
- Harder: one more operator-created Secret (a `deploy.ps1` check, a throwaway value in CI, a runbook entry). Rotating it needs both pods restarted.
- Residual: anyone who can read Secrets in namespace `shopkube`, or sniff in-cluster plain HTTP, can reserve. Accepted for the local demo (no TLS, see spec section 6).
- Follow-up: move to Option 2 or 3 (or mTLS) when TLS or more service-to-service calls arrive; revisit together with ADR-0001's RS256 follow-up.

Found in the build (2026-12-16, REQ-002; decision unchanged):
- product-service ignores `X-Service-Token` when an `Authorization` header is present. A bad JWT with the right credential gets 401; a valid user JWT gets 403. order-service sends only `X-Service-Token` on reserve (`OrderFlowTest` asserts no `Authorization` there).
- A credential mismatch between order and product is invisible to the probes: every checkout gets 502 `reservation failed` (outcome `service_credential_rejected`) while pods stay Ready. Runbook R6 (`docs/runbooks/cart-order-jwt.md`) is the first check.
- Restarting only one of the two pods after a rotation produces that same 502 state. Both pods must restart together.
- Order maps a reserve 401 or 403 to 502, never to 401, so a shopper cannot tell a credential fault from a stock fault except by the log (AC-13).
- The credential is compared as SHA-256 digests with `MessageDigest.isEqual`, so the check does not leak its length or content through timing.
- `frontend/nginx.conf` and the dev proxy `frontend/proxy.conf.js` both strip the header on `/api/products`. A change to one must be made in both.
