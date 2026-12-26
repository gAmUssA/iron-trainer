---
# iron-trainer-afyg
title: Read only the newest metrics row for race readiness
status: completed
type: task
priority: normal
created_at: 2026-12-26T14:25:24Z
updated_at: 2026-12-26T14:28:57Z
---

Part of epic iron-trainer-f36g (performance and cost reduction).

GET /api/metrics/readiness loads every metrics_daily row of the athlete (one per calendar day, 1000+ over a multi-year history) only to read the CTL of the newest one.

- [x] Add a seeded test that pins the exact JSON, with and without metrics history, and the metrics rows loaded; run it on the old code
- [x] Read the newest row alone
- [x] Measure rows and result bytes before and after
- [x] Full backend test suite green

## Findings

Fixture: one athlete with 400 days of `metrics_daily`, a second athlete with 400 more. One `GET /api/metrics/readiness`:

| metrics read | rows | value bytes | bytes on the wire | statements in the request |
|---|---|---|---|---|
| before | 400 | 8,760 | 21,160 | 4 |
| after | 1 | 34 | 65 | 4 |

Rows and statements come from Hibernate statistics, bytes from the PostgreSQL driver's protocol trace (wire bytes add the 31 bytes of framing per six-column row to the value bytes the driver logs). The cost before grows by one row per day of history; after it is constant.

Equivalence: `(athlete_id, date)` is the primary key, so dates are unique per athlete and the last row of an ascending list is the first row of a descending one. No rows gives null either way.

## Summary of Changes

- `RaceReadinessResource` reads the newest `metrics_daily` row with `order by date desc` and a limit of one instead of listing the whole history.
- `RaceReadinessTest` pins the exact JSON with history and with none, the statement count (4) and the metrics rows loaded (1). On the old code both JSON assertions pass and only the row count fails (400).
- Full backend suite: 345 tests, 0 failures.
