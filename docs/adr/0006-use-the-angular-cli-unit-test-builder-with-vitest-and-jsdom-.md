# ADR-0006: Use the Angular CLI unit-test builder with Vitest and jsdom for frontend tests

Status: accepted (2026-12-15 07:42, yogeshfromchennai) · Date: 2026-12-15 · Work item: REQ-003
<!-- Status: proposed → accepted (set by Agentic SDLC when the design gate is approved) → superseded by ADR-nnnn -->

## Context
- `frontend/` has no tests, no `test` target in `angular.json` and no test packages in `package.json`. CI job `frontend` only builds (`.github/workflows/ci-cd.yml`).
- `specs/REQ-003.md` section 7 and AC-21 require characterization tests and component, service, interceptor and guard tests in the CI `frontend` job. `docs/standards/testing.md`: no real network or clock.
- The frontend is on Angular 22 with `@angular/build` (application builder). Since Angular 21 the CLI's default unit-test builder (`@angular/build:unit-test`) runs Vitest; Karma is deprecated.

## Decision drivers
- Runs headless on `ubuntu-latest` and Windows dev machines without a browser install.
- Supported by the Angular CLI version in use; few new packages.
- Fast enough to run on every push.

## Options considered
### Option 1: `@angular/build:unit-test` with Vitest and jsdom
- Pros: the CLI default for Angular 21+; reuses the existing builder; no browser needed; fake timers for expiry tests; MIT.
- Cons: jsdom is not a real browser (layout and focus are approximate); new tooling for the team.

### Option 2: Karma + Jasmine + headless Chrome
- Pros: real browser; long Angular history.
- Cons: Karma is deprecated; needs Chrome in CI and on dev machines; more packages.

### Option 3: Jest (`jest-preset-angular`)
- Pros: widely known.
- Cons: third-party preset that must track Angular 22; not the CLI default.

## Decision
We will add a `test` target using `@angular/build:unit-test` with Vitest and jsdom (dev dependencies `vitest` and `jsdom`, versions the Angular 22 CLI supports), run as `npx ng test --watch=false` in the CI `frontend` job.

## Consequences
- Easier: every later frontend item has a test command; Angular `HttpTestingController` and `RouterTestingHarness` work as usual.
- Harder: real-browser checks (focus order, screen reader) stay manual or in UAT.
- Follow-up: the repo owner adds `test: npx ng test --watch=false` to the frontend component in `sdlc.config.yaml` and CLAUDE.md (spec section 7). End-to-end browser tests (e.g. Playwright) are out of scope.
