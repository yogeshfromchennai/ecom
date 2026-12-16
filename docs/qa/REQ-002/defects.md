Verdict: BLOCKED: 1 release blocker (D2) open; fix T23 created (round 1 of 2)

<!-- Format: short. Keep this document under 400 words. -->

# Defects: REQ-002 KAN-11: Secure cart and order APIs with JWT and take user from token

| Defect | Severity | Blocker | Action |
| --- | --- | --- | --- |
| D1 metric not measurable from logs | medium | no | open, human decides at gate |
| D2 PageNotFound logs raw old-route path (SEC-7) | medium | yes | fix T23 |
| D3 quantity overflow 500 | medium (was low) | no | open, human decides at gate |
| D4 non-contract error bodies | low | no | open, human decides at gate |
| D5 duplicate Authorization forwarded joined | medium (was low) | no | open, human decides at gate |
| D6 PageNotFound log leak on /orders/bob | low | n/a | duplicate of D2 |

## Notes
- D2: SEC-7 fails (security control). One logger setting fixes D2 and D6.
- D3: 500 on owner's own input; DELETE /cart/me workaround; quantity validation out of scope.
- D5: fails closed with real cart-service (401); no cross-user effect observed.
- AC-17 and pod Ready (P5) are accepted gaps per specs/REQ-002.md Decisions, not defects.
