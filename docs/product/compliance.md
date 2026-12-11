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
| JWT signing key, admin credentials | Secret `auth-secrets` | auth-service pod env | Not in git or images (REQ-001) |

## Retention and deletion
- Users kept until deleted; no deletion path yet (REQ-001, operator removes keys manually).

## Audit logging
<!-- Which actions are logged, with which fields, how long logs are kept. -->
- auth-service logs register, login, admin seed and rejected-token events with timestamp, outcome, username hash and request id; never passwords, hashes, tokens or keys (REQ-001). Retention: cluster log default.
