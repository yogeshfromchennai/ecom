# ADR-0001: Issue HS256 JWTs from auth-service with a Secret-held shared key and Spring Security Nimbus

Status: accepted (2026-12-11 12:58, yogeshfromchennai) · Date: 2026-12-11 · Work item: REQ-001
<!-- Status: proposed → accepted (set by Agentic SDLC when the design gate is approved) → superseded by ADR-nnnn -->

## Context
- ShopKube has no identity today; cart and order calls are anonymous (`cart-service/.../CartController.java` takes the user from the path).
- REQ-001 adds auth-service to issue tokens; REQ-002 makes cart and order services verify them. All run in one namespace, one team, minikube.
- Spec REQ-001 Q4 and BR-7 assume HS256 with a 32+ byte key from Kubernetes Secret `auth-secrets`; 1 h expiry, no revocation.

## Decision drivers
- Every service that verifies tokens must do it the same way (REQ-002).
- No committed secrets; key from a Secret only (BR-7, AC-13).
- Fixed algorithm, reject `alg=none` (spec section 6).
- Smallest setup for a single-team minikube product; use the Spring Boot 3.3.5 stack already in use.

## Options considered
### Option 1: HS256 shared key, Spring Security OAuth2 Resource Server (Nimbus JOSE + JWT)
- Pros: one Secret, no key distribution service; `NimbusJwtEncoder`/`NimbusJwtDecoder.withSecretKey(...).macAlgorithm(HS256)` are in the Spring Boot BOM (Apache 2.0); the same decoder config works in cart and order services.
- Cons: every verifier also holds the signing key and could mint tokens; rotation invalidates all tokens.

### Option 2: RS256 key pair, auth-service publishes JWKS
- Pros: verifiers hold only the public key; standard for multi-team systems.
- Cons: key pair generation, storage and a JWKS endpoint; verifiers depend on auth-service at startup; more than the spec needs today.

### Option 3: HS256 with jjwt library
- Pros: small, popular (Apache 2.0).
- Cons: a second JWT library next to Spring Security's own; REQ-002 verifiers would still be configured by hand.

## Decision
We will sign JWTs with HS256 using a 32+ byte key from Secret `auth-secrets` (env `JWT_SECRET`), encoded and decoded with Spring Security's Nimbus support, and every verifying service will use the same decoder setup.

## Consequences
- Easier: REQ-002 reuses `spring-boot-starter-oauth2-resource-server` with one property-driven decoder.
- Harder: compromise of any verifying pod exposes the signing key; key rotation logs everyone out.
- Follow-up: revisit RS256 + JWKS (Option 2) if services or teams multiply, or if the key reaches more than three services.

Found in the build (2026-12-14, REQ-001; decision unchanged):
- Verifiers must not use Spring defaults. The auth-service decoder pins HS256, requires `exp`, a non-blank `sub` and `roles` limited to `CUSTOMER` or `ADMIN`, and allows 60 s clock skew (`token/JwtConfig`). Spring's default timestamp check accepts a token without `exp`. REQ-002 must copy these rules.
- The same key also derives the audit username hash (HMAC-SHA256, SEC-8, `audit/UsernameHasher`). Anyone with `JWT_SECRET` can match usernames in logs. Rotating the key changes the hashes as well as the tokens.
- Startup refuses a key that is blank, `changeme`, a single repeated character, or under 32 bytes (`token/JwtConfig`). Messages never print the key.
- Build uses Spring Boot 3.3.13, not 3.3.5 as in the spec. 3.3.x is out of OSS support; the accepted gap is in `specs/REQ-001.md` Decisions.

Found in REQ-002 (2026-12-16; decision unchanged):
- The trigger in Follow-up is met: the key now reaches four services (auth, cart, order, product). Spec R2 (`specs/REQ-002.md`) records the residual risk: any key holder can mint any user's token. Accepted for the local demo only; RS256 with JWKS before real data or non-local use.
- The verifiers copy the rules above (ADR-0004). Each holds the key, so each can derive the same username hash (product-service's audit copy takes the key too).
- The key rules (32+ bytes, no placeholder) are the same in all four services. A key change needs all four restarted (runbook: `docs/runbooks/cart-order-jwt.md`, "Rotate a Secret").
