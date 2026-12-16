# REQ-002 CVE check (REL-2, SEC-9)

**Result: not run.** No vulnerability scan was run or attempted for cart-service, order-service or product-service. No CVE findings are claimed, either way. This is not a clean result.

## Why not run

- Blocker recorded in the plan: the CVE scan needs an NVD API key and a person to run it (`docs/plan/REQ-002/README.md:52`; `docs/plan/REQ-002/test-plan.md` SEC-9 row). Neither was available to this task.
- No scanner is configured in the repo: the three poms and `sdlc.config.yaml` have no OWASP dependency-check, and the backend component has no `audit` command (only the frontend has `npm audit`).
- A scanner that needs no NVD key and no pom change exists (trivy, Dependabot; see Follow-up). It was not tried in this task.

## SEC-9 version check (done)

| Item | Expected | Found |
|---|---|---|
| Spring Boot parent, cart-service | 3.3.13 | 3.3.13 |
| Spring Boot parent, order-service | 3.3.13 | 3.3.13 |
| Spring Boot parent, product-service | 3.3.13 | 3.3.13 |

Moved from 3.3.5 to 3.3.13 in cart, order and product. There is no jjwt dependency. JWT validation uses nimbus-jose-jwt, pulled in by `spring-boot-starter-oauth2-resource-server`.

## Resolved runtime versions

Source: the `spring-boot-starter-parent` 3.3.13 dependency management, as seen in `mvnw -f <svc>/pom.xml dependency:list` on 2026-12-15. The raw output was not saved to a file, so treat these as unverified notes and re-run the command to confirm. The output contains no vulnerability data, so it says nothing about whether these versions are affected by CVEs.

Identical in all three unless noted.

| Library | Version |
|---|---|
| spring-boot, starters | 3.3.13 |
| spring-security (core, web, config, oauth2-*) | 6.3.10 |
| spring-framework (core, web, webmvc, ...) | 6.1.21 |
| nimbus-jose-jwt | 9.37.3 |
| tomcat-embed-core, -el, -websocket | 10.1.42 |
| jackson-databind, -core, -annotations | 2.17.3 |
| logback-classic, -core | 1.5.18 |
| log4j-api, log4j-to-slf4j | 2.23.1 |
| snakeyaml | 2.2 |
| micrometer-core | 1.13.15 |
| slf4j-api | 2.0.17 |
| cart-service only: spring-data-redis, spring-data-commons | 3.3.13 |
| cart-service only: lettuce-core | 6.3.2.RELEASE |
| cart-service only: netty-* | 4.1.122.Final |
| cart-service only: reactor-core | 3.6.18 |

## Merge-time gap and decision needed

- `docs/design/REQ-002/README.md:74` and `docs/design/REQ-002/security.md:70` require the CVE check before merge. `docs/plan/REQ-002/test-plan.md:90` says: "no unaccepted high CVE or finding".
- `docs/plan/REQ-002/release-plan.md:27` requires "CI green (REL-2, REL-4)". No CVE step exists in the three poms, `sdlc.config.yaml` or `.github/workflows/ci-cd.yml` (its only audit-related line is `npm install --no-audit`). So CI green cannot show a CVE check for the backend services, and this release gate is **unmet too**.
- The check has not been done, so the merge condition is **not met**. Both gaps fall under the same pending decision below.
- A keyless scan before merge looks feasible (`trivy fs` on each service folder, or Dependabot alerts on the repo), but I have not verified that trivy is installed here or that Dependabot is enabled, so this is an assumption. The plan lists the gap as risk RK-3 (`docs/plan/REQ-002/release-plan.md:18`, "Gate accepts gap"). That is a risk-table entry, not a recorded decision.
- `specs/REQ-002.md` (Decisions) has no entry accepting this gap. **Acceptance is pending a human decision.** The repo owner must either (a) run a scan before merge, or (b) record in the spec Decisions that merging without a scan is accepted.

## Follow-up (RK-3 stays open)

Run a scanner against the versions above, ideally before merge: `trivy fs` or GitHub Dependabot alerts (no NVD key, no pom change), or OWASP dependency-check (needs the NVD key). Fix or waive any high or critical finding. Update this file with the tool, its version, the database date and the findings.
