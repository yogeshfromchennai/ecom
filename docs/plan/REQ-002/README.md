# Plan: REQ-002 KAN-11: Secure cart and order APIs with JWT and take user from token

<!-- Format: short. Keep this document under 600 words. Refer to other documents by ID (AC-3, BR-2, Q4, a file path) instead of copying them. A section that does not apply gets one line: "n/a: <reason>". Prefer tables and one-line bullets to prose. Ask only questions that block approval or change scope. -->

Status: proposed · Spec: specs/REQ-002.md · Design: docs/design/REQ-002/

## 1. Scope confirmation
- In: AC-1 to AC-19, design Option A, SEC-6, SEC-9, SEC-10, TEST-1, TEST-2, REL-1 to REL-4.
- Out: spec exclusions (login is REQ-003), K1.
- Feature flag: no.

## 2. Work breakdown
|Covers|Task|
|-|-|
|AC-1, AC-2, BR-5|T5, T10|
|AC-3 to AC-6, BR-1, BR-2|T4-T6, T8, T10, T14, T17|
|AC-7 to AC-10, AC-19|T10, T14|
|AC-11, BR-3|T4, T6, T8|
|AC-12, BR-4|T7, T14|
|AC-13, AC-14, AC-18|T9, T10|
|AC-15 to AC-17|T4, T6-T8, T11, T14|
|OPS-1 to OPS-11|T4, T6-T14, T16|
|SEC-1 to SEC-11|T4-T12, T14, T16, T19|
|TEST-1, TEST-2|T18, T1-T3|
|REL-1 to REL-4|T15, T19, T4/T6/T8, T14|

## 3. Technical tasks
Files: `.sdlc/plans/REQ-002.json`. Agent: dev-test-writer for test tasks, else dev-coder.

|Task: title|Area, size|After|
|-|-|-|
|T1-T3: characterization (cart, order, product)|test M,M,S|none|
|T4: cart security|backend L|T1-T3|
|T5: cart `me`|api M|T4|
|T6: product security|backend L|T1-T3|
|T7: reserve credential|api M|T6|
|T8: order security|backend L|T1-T3|
|T9: order clients|backend M|T8|
|T10: checkout, `me`|api L|T9|
|T11: manifest, non-root|devops M|T1-T3|
|T12: nginx, proxy note|frontend S|T1-T3|
|T13: deploy preflight|devops S|T1-T3|
|T14: CI e2e|devops M|T5,T7,T10-T12|
|T15: probe|devops S|T1-T3|
|T16: runbook, README|docs M|T11,T13,T15|
|T17: OpenAPI|docs S|T1-T3|
|T18: load script|test S|T5,T10|
|T19: CVE record|devops S|T4,T6,T8|

## 4. Dependencies and sequencing
- Work items: REQ-001 merged (`blocked_by` recorded). REQ-002 merges alone (Q1(a)); REQ-003 follows and REQ-004 waits for this. Neither recorded as a dependency (deadlock, cycle).
- External: NVD API key and a person for the CVE scan; a person for Secrets, deploy, purge, UAT, TEST-1.
- Waves: T1-T3; T4, T6, T8, T11-T13, T15, T17; T5, T7, T9, T16, T19; T10; T14, T18.
- Critical path (5): T2, T8, T9, T10, T14.

```mermaid
flowchart LR
  A[T1-T3] --> T4 --> T5 --> T14
  A --> T6 --> T7 --> T14
  A --> T8 --> T9 --> T10 --> T14
  A --> B[T11,T12] --> T14
```

## 5. Effort and capacity
- 19 tasks, 5 waves, 3 coders (wave 2 needs 3 rounds).
- Likeliest retries: T4, T6, T8 (may exceed 300 lines), T10, T14.

## 6. Plan risks
- Q1 decided (a): merge alone; UI cart, checkout and orders are broken on `main` until REQ-003 (RK-1 accepted).
- `auto_merge: true` stays; no PR hold.
- `k8s/check-manifest.ps1` fails today (by reading): no `JWT_SECRET` in cart, order. T11 fixes.
- Auth `BuildWiringTest` requires matching Dockerfile lines (T11).
- REQ-004 is in development on the same files; hold its coder.
- REL-3 lacks design; assumed: per-request log of method, route template, status, `requestId`.
- CI e2e fails from T4 until T14.
- Local `main` is behind `origin/main`: fetch first.
