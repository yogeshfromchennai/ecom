# Product overview

<!-- Product-wide facts that every work item builds on. Agents read this before writing a spec and add what a
work item introduces (a new role, a new stakeholder). People own it: edit it freely; it is never overwritten. -->

## Objectives
- ShopKube is a small e-commerce demo on Kubernetes (product, cart, order services, Angular frontend). Accounts (KAN-8, starting with REQ-001) make carts and orders private to each shopper.
-

## Stakeholder register
| Stakeholder | Role / interest | Decides on | Contact |
| --- | --- | --- | --- |
| Product owner (Jira KAN-8, KAN-10) | Asks for features | Scope and priority | Jira |
| Repo owner | Approves gates, operates minikube and Secrets | Approval, deployment | repo |

## Personas and roles
| Persona / role | Goals | Can do | Cannot do |
| --- | --- | --- | --- |
| Anonymous visitor | Browse, then sign up | Register, log in | See account data |
| CUSTOMER (shopper) | Private cart and orders | Log in, read own profile (`/auth/me`) | Assign roles |
| ADMIN | Operate the shop | Log in; seeded from a Secret at startup | Be created via the API |

## Glossary
| Term | Meaning |
| --- | --- |
| JWT | Signed token returned by login, valid 1 hour, claims `sub` (username) and `roles` |
| auth-service | Service that registers users, logs them in and issues JWTs (REQ-001) |
