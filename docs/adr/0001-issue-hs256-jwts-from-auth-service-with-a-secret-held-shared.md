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
