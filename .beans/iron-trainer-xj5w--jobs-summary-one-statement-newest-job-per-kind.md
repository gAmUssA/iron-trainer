---
# iron-trainer-xj5w
title: 'Jobs summary: one statement, newest job per kind'
status: completed
type: task
created_at: 2026-12-26T14:05:14Z
updated_at: 2026-12-26T14:05:14Z
---

Part of epic iron-trainer-f36g (performance and cost reduction).

GET /api/jobs/summary issues 2 statements and loads up to 200 terminal jobs with their result_json blobs to keep one per kind. Replace with one portable HQL statement (max(id) grouped by kind and terminal/active) that loads only the rows it returns.

- [x] Tests: one row per kind for terminal and active, athlete scoping, key order, legacy-identical response on a ~110-job fixture
- [x] Measure before: statements, job rows loaded, result_json bytes loaded
- [x] Single-statement query in JobResource.summary
- [x] Measure after and pin statement and row counts in a test
- [x] Full backend test suite green
- [x] PR open, CI green, reviews handled

## Summary of Changes

PR #161. `JobResource.summary` runs one HQL statement (`max(id)` grouped by kind and terminal-or-active) and loads only the jobs it returns. On a 110-job fixture: statements 2 to 1, job rows loaded 110 to 10, result_json bytes loaded 96,307 to 1,827, response byte-identical (3,646 bytes). `JobSummaryTest` pins one row per kind, athlete scoping, key order, the statement and row counts, and the legacy-identical response.

Behaviour change: a kind whose newest terminal job is older than the 200 newest terminal jobs is now listed, as ADR 0029 specifies. The production query plan was not measured.
