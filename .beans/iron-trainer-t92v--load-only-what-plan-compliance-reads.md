---
# iron-trainer-t92v
title: Load only what plan compliance reads
status: completed
type: task
created_at: 2026-12-26T14:30:14Z
updated_at: 2026-12-26T14:30:14Z
---

Part of epic iron-trainer-f36g (performance and cost reduction).

GET /api/plan/compliance loads every planned workout of the active plan and every non-duplicate activity of the athlete as full entities. It reads five workout fields, and tss and moving time of the activities workouts are matched to.

- [x] Select the five workout columns in the same order as before
- [x] Select id, tss and moving time of matched activities only, still filtered by athlete and non-duplicate; skip the query when nothing is matched
- [x] Keep the active-plan lookup as its own statement (ADR 0032: no plan gives a null recent, a plan without workouts gives zeros)
- [x] Tests: no active plan, active plan without workouts, matched activity flagged duplicate
- [x] Measure statements, rows and bytes before and after; identical JSON
- [x] Full backend test suite

## Summary of Changes

The endpoint keeps the active-plan lookup, then selects five columns of the plan's workouts in `(date, id)` order, then id, tss and moving time of the activities those workouts are matched to, filtered by athlete and non-duplicate as before. With nothing matched it does not query activities. `Compliance` takes `Planned` and `Actual` records; the weekly check-in still loads full entities and converts them.

Measured through a TCP proxy in front of Postgres on an account with 2,497 non-duplicate activities and a 155-workout plan, 87 workouts matched to 76 activities of which 3 are flagged duplicate. 40 calls after 5 warm-up calls, three rounds:

- Bytes from the database per call: 801,169 before, 17,915 after.
- Rows per call: 1 plan, 155 workouts and 2,497 activities before; 1 plan, 155 workouts and 73 activities after.
- Statements per call: 4 before and after (token, plan, workouts, activities); 3 after when nothing is matched. No transaction either way.
- Median endpoint time with no added delay: 7.6 to 10.0 ms before, 2.8 to 5.9 ms after.
- Median endpoint time with 20 ms added per round trip: 103.5 to 104.7 ms before, 98.6 to 100.2 ms after.
- The response was byte-identical for accounts with no plan, 2,500 activities and 12,000 activities.

`ComplianceResourceTest` gains three tests: no active plan, an active plan without workouts, and matches that are a duplicate, another athlete's activity or missing.
