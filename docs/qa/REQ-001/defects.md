Verdict: BLOCKED: 1 open blocker (D1, fix T21). Exit criteria not met.

# Defect triage: REQ-001

| Defect | Severity | Blocker | Action |
| --- | --- | --- | --- |
| D1 Admin seed skipped when Redis down at boot | medium | yes (must AC-12) | fix T21 |
| D2 503s not counted in auth.register/login counters | low | no | open for QA gate |

Duplicates: none.

## Reasons
- D1: AC-12 is must and fails when Redis is down at boot (lld.md:117 skips the seed). Medium, not high, because a restart after Redis returns is a workaround. Blocker because a must AC fails.
- D2: AC-2 is the wrong citation. No must or should AC covers counters. store_error and admin_seed WARN logs (operations.md:48) are a workaround.

## Exit criteria (test-plan.md)
| Criterion | Status | Why |
| --- | --- | --- |
| All must ACs pass in automated tests | unmet | AC-12, 15, 18 only on fake Redis; Redis integration tests skipped (no Docker); AC-17 image not built; AC-12 fails (D1) |
| Regression suite green | unmet, not testable | 258 pass, 5 skipped (Redis); counts differ by report (263, 248, 243) |
| NFR targets met | unmet, not tested | no Redis or load tool; performance N/A |
| No open high findings | met | none high |
| Security controls | unmet, not testable | SEC-1 (nginx) and SEC-7 (Redis auth, NetworkPolicy) static only |
| AC-16 routing (should) | unmet, not tested | no nginx |

## Not testable here (no Redis, Docker or nginx)
Real-Redis AC-12, 15, 18; AC-16; AC-17 image; NFR latency and capacity; SEC-1, SEC-7; live 413 check; UAT scenarios 1-3; UI and browsers; cart through nginx.

## Accepted gaps (spec Decisions)
- SEC-11 dependency CVE scan: ACCEPTED, Decisions 2026-12-13 15:56. Gate to confirm.
- Docker/Redis start (Decisions 2026-12-14 05:03): not accepted. Docker still not running, so Redis checks stay unmet.

## Notes for the gate
- D1: AC-12 conflicts with lld.md:117. Human decides whether spec or design changes.
- Unrecorded (exploratory C2): Kelvin sign U+212A may pass BR-1 after lower-casing. Not triaged; QA to test username "Kate" expecting 400.
- sdlc env down fails on Windows; ng serve may still run on ports 8201-8206.
