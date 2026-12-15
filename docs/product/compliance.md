# Security, privacy and compliance obligations

<!-- The rules this product must follow. Seeded from project.compliance in sdlc.config.yaml; people complete it.
Specs cite these obligations; the req-nfr-analyst checks each new work item against them. -->

## Obligations
| Source (law, standard, contract) | Obligation | How we meet it | Evidence |
| --- | --- | --- | --- |
|  |  |  |  |

## Sensitive data inventory
<!-- Summary of PII, financial and secret data: where it lives, who can access it, how it is protected. -->
| Data | Where stored | Access | Protection |
| --- | --- | --- | --- |
| Username (PII) | Redis, `auth:user:` keys | auth-service only | Never logged; hashed in audit logs (REQ-001) |
| Password hash (secret) | Redis | auth-service only | BCrypt, never returned or logged (REQ-001) |
| JWT signing key, admin credentials | Secret `auth-secrets` | auth-service pod env; signing key also cart, order and product pods (REQ-002) | Not in git or images (REQ-001) |
| Carts and orders (PII, linked to username) | Redis `cart:` keys; order-service memory | The owning user only (REQ-002) | Token checks; raw username never logged (REQ-002) |
| Session token (secret) and username (PII) | Browser memory and `sessionStorage` | The user's tab; any script in the page | Same-origin only, 1 h expiry, cleared on logout or 401, never logged (REQ-003) |

## Retention and deletion
- Users kept until deleted; no deletion path yet (REQ-001, operator removes keys manually).

## Audit logging
<!-- Which actions are logged, with which fields, how long logs are kept. -->
- auth-service logs register, login, admin seed and rejected-token events with timestamp, outcome, username hash and request id; never passwords, hashes, tokens or keys (REQ-001). Retention: cluster log default.
- cart, order and product services log rejected tokens, refused reserve calls and checkout outcomes; never tokens, keys or raw usernames (REQ-002).
