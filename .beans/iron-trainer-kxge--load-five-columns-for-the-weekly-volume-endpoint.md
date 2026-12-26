---
# iron-trainer-kxge
title: Load five columns for the weekly volume endpoint
status: completed
type: task
created_at: 2026-12-26T14:07:21Z
updated_at: 2026-12-26T14:07:21Z
---

Part of epic iron-trainer-f36g (performance and cost reduction).

GET /api/metrics/weekly loads every non-duplicate activity of the athlete as a full entity (23 columns) and reads five fields.

- [x] Measure result-set bytes and endpoint time before and after on a 2,700-activity account
- [x] Select only start date, sport, moving time, distance and tss; same filter and order, no date cutoff, no SQL aggregation
- [x] Endpoint test with a seeded fixture and exact JSON
- [x] Full backend test suite

## Summary of Changes

The endpoint selects start date, sport, moving time, distance and tss as rows, with the same filter and order, and sums them in Java as before. `Dashboards.weeklyVolume` takes those rows as `WeeklyRow` records.

Measured on a 2,700-activity account through a TCP proxy in front of Postgres, 40 calls after 5 warm-up calls, three rounds:

- Bytes from the database per call: 725,746 before, 191,886 after.
- Median endpoint time with no added delay: 11.0 to 13.7 ms before, 7.0 to 9.5 ms after.
- Median endpoint time with 20 ms added per round trip: 59.4 to 61.0 ms before, 55.8 to 57.4 ms after.
- Database round trips per call: 2 before and after.
- The response was byte-identical for three accounts and four `weeks` values.

`WeeklyResourceTest` pins the exact JSON, two statements per call and no activity entity loads.
