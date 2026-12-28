---
# iron-trainer-5q39
title: Read stored WHOOP days in one query during a sync
status: completed
type: task
priority: normal
created_at: 2026-12-26T20:37:14Z
updated_at: 2026-12-26T21:25:03Z
---

Part of epic iron-trainer-f36g (10x Win Hunt).

WhoopSync.upsert looked up every cycle on its own inside one transaction. A five-year full sync spent 51 to 54 s of the 60 s limit there at a 24 ms round trip and failed at 30 ms.

- [x] Load the stored rows for the affected dates in one query
- [x] Keep the API and ZIP precedence rules, two incoming rows for one date included
- [x] Tests: same rows as a lookup per row, statement bound, rollback
- [x] Measure full, daily and first sync before and after, and bad conditions

## Summary of Changes

- `WhoopSync.upsert` reads the athlete's stored rows from the first to the last incoming date in one query, then applies the same precedence rules. A row it inserts is kept for comparison with a later row for the same date.
- `WhoopUpsertTest` compares 490 combinations of a stored row and two incoming rows with a lookup per row, limits the statement count, and checks rollback and retry.
- Five-year full sync over mixed ZIP and API rows, 3 runs each. At 24 ms the write took 55 to 58 s before and 0.4 to 0.5 s after. At 30 and 60 ms every run failed on the 60 s limit before; all succeed after, in 0.5 and 0.9 s.
- The total time improves little (about 252 s to 202 s at 24 ms), because the paced requests to WHOOP take about 194 to 202 s.
- The ZIP import does not use this code and is unchanged.
