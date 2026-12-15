# REQ-002 CVE check (REL-2, SEC-9)

**Result: not run.** No vulnerability scanner could be run for cart-service, order-service or product-service. No CVE findings are claimed, either way.

## Why not run

- No Maven scanner is configured. The three poms and `sdlc.config.yaml` have no OWASP dependency-check, no `audit` command for the backend component (only the frontend has `npm audit`), and no other scanner.
- Adding a scanner plugin and downloading its CVE database is outside this task. It would also change the poms and add a network dependency.
- `mvnw.cmd dependency:list` ran. It lists versions only and reports no vulnerabilities.

## SEC-9 version check (done)

| Item | Expected | Found |
|---|---|---|
| Spring Boot parent, cart-service | 3.3.13 | 3.3.13 |
| Spring Boot parent, order-service | 3.3.13 | 3.3.13 |
| Spring Boot parent, product-service | 3.3.13 | 3.3.13 |

All three services are off 3.3.5. There is no jjwt dependency. JWT validation uses nimbus-jose-jwt, pulled in by `spring-boot-starter-oauth2-resource-server`.

## Resolved runtime versions (`mvnw -f <svc>/pom.xml dependency:list`, 2026-12-15)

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

## Follow-up (RK-3 stays open)

Run a scanner before release, for example OWASP dependency-check, `trivy fs`, or GitHub Dependabot alerts, against the versions above. Fix or waive any high or critical finding. Update this file with the tool, its version, the database date and the findings. Until then the release gate accepts this gap, as RK-3 states.
