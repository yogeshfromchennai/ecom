# Security design and threat model: REQ-002 KAN-11: Secure cart and order APIs with JWT and take user from token

<!-- Format: short. Keep this document under 700 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

<!-- Filled by the design-security-reviewer, after the other workstreams. -->

## Data flow
```mermaid
flowchart LR
  U[Attacker]
  subgraph K[shopkube, HTTP]
    N[nginx]
    A[auth *]
    C[cart *]
    O[order * +]
    P[product * +]
    R[(Redis)]
    X[any other pod]
  end
  U -->|TB1 NodePort| N
  N -->|TB2| A & C & O & P
  O -->|Authorization| C
  O -->|X-Service-Token| P
  C --> P
  A & C --> R
  X -.->|bypasses nginx| C & O & P
```
`*` `JWT_SECRET`, `+` service credential.

## Threat model (STRIDE)
| Threat | Where | Sev | Mitigation required |
| --- | --- | --- | --- |
| S/E: key holder mints any token (R2) | four services | H | SEC-8; residual below |
| S/E: forged or weak-key token accepted | verifiers | H | SEC-1 |
| T/I/E: other user's data (BOLA) | cart, order | H | SEC-2 |
| S/E: user or minted JWT gains reserve | product | H | SEC-3 |
| S: weak or leaked credential | order, product | M | SEC-4 to SEC-6 |
| I: secrets or names in logs, errors | all | M | SEC-7 |
| I: new registrant sees old cart (R1) | Redis | M | SEC-11 |
| R: action not traceable | all | L | SEC-7; cart edits unaudited |
| D: stock drain (K1); no rate or body limits; log flood | shop APIs | M | Accepted (spec section 6) |
| I/S: plain-HTTP sniffing and replay | TB1, TB2 | M | Accepted locally; TLS before other use |
| E: vulnerable components; root pods hold keys | three services | M | SEC-9, SEC-10 |

OWASP: A01/API1/API5, A02, A05, A06, A07, A09, API4.

## Security design
- Access: BR-1, BR-3, BR-4, in each module's `security/` chain (ADR-0004).
- `Authorization` over `X-Service-Token` (api.md): **agreed**; fails closed.
- nginx (open in ADR-0003): **strip the header**, so a leaked credential is useless via the NodePort. This overrides "nginx unchanged" (spec section 4, README, operations.md).
- Input, output: typed bindings, fixed errors.
- Secrets, audit: operations.md.
- At rest: Redis unencrypted (accepted locally).
- Dependencies: security starters. cart, order, product are on Boot **3.3.5**, not 3.3.13 (README). No CVE scan run.
- Compliance: no obligations listed.

**R2 residual (H impact, low likelihood).** ADR-0001's trigger is met: a compromised key holder can act as any user. Product needs the key only to answer 403 (AC-12). The gate must record acceptance for the local demo only, with RS256 and JWKS required before real data or non-local use.

## Verdict
**OK with mitigations**, if the gate accepts R2.

- SEC-1: Copy the `JwtConfig` rules and key check exactly (HS256 only, `exp`, `sub`, `roles`, 60 s skew); header token only, ignored on public routes; AC-4 table in every module.
- SEC-2: Deny by default. Cart key, order owner and list filter come only from `Jwt.getSubject()`, never the request or cart response.
- SEC-3: Only the `X-Service-Token` check grants `SERVICE_RESERVE`: reserve route only, no `Authorization` header of any scheme, constant-time compare. Test that no JWT claim yields it.
- SEC-4: order and product refuse to start if `RESERVE_SERVICE_TOKEN` is under 32 bytes, a placeholder, not visible ASCII (no spaces), or equals `JWT_SECRET`; no default, never printed.
- SEC-5: order sends the credential only on reserve and `Authorization` only to cart (tests assert both absences); downstream messages are relayed only for 404 and 409.
- SEC-6: Add `proxy_set_header X-Service-Token "";` to `location /api/products` in `frontend/nginx.conf`; CI asserts 401 via `/api` with the real credential.
- SEC-7: Never log tokens, auth headers, keys, raw usernames (including paths like `/cart/bob`), downstream bodies or exception messages; `server.error.include-*=never`; no DEBUG web or security logs; `usernameHash` as `UsernameHasher`; `X-Request-Id` only if `^[A-Za-z0-9-]{1,64}$`; log-capture tests.
- SEC-8: `check-manifest.ps1` limits `JWT_SECRET` to auth, cart, order, product and the credential to order, product; CI masks random values, passes them on stdin, no `set -x`.
- SEC-9: Move cart, order and product to Boot 3.3.13; check dependencies for high or critical CVEs before merge.
- SEC-10: Run those three as non-root (Dockerfile `USER 10001`, `runAsNonRoot`).
- SEC-11: Runbook purges `cart:*` after rollout (R1).
