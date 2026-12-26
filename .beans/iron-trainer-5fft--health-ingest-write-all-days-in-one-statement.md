---
# iron-trainer-5fft
title: 'Health ingest: write all days in one statement'
status: completed
type: task
priority: normal
created_at: 2026-12-26T13:57:16Z
updated_at: 2026-12-26T14:26:37Z
---

Part of epic iron-trainer-f36g (10x Win Hunt).

POST /api/health/ingest opens one transaction per day (3 round trips for a stored day, 4 for a new one), so the app's 7-day foreground sync costs 24 trips and a first 180-day backfill costs 723.

- [x] One INSERT ... ON CONFLICT over uq_daily_recovery_athlete_date, COALESCE per field
- [x] Per-day fallback so one bad day does not fail the others
- [x] Tests: merge, bad day, unauthenticated, concurrent posts, write-statement and query bounds; each shown failing on the old code where it applies
- [x] Before/after measurements and bad conditions
- [x] Check the production (native) image stores the same data

## Summary of Changes

- `DailyRecoveryStore` writes all days with one auto-committed `INSERT ... SELECT FROM unnest(...) ON CONFLICT (athlete_id, date) DO UPDATE`, `COALESCE` per field, rows ordered by date so concurrent posts cannot deadlock.
- When that statement fails, each day is retried alone.
- `HealthIngestBulkTest` covers merge rules, all columns, a bad day, an unauthenticated post, a failing audit log, concurrent posts and the statement bound.
- At a 24 ms database round trip: 7 stored days 700 ms / 24 trips -> 117 ms / 4; first 180 days 20.4 s / 723 -> 123 ms / 4.
- The native production image stored the same data, including the bad-day retry.
- Known cost: `ON CONFLICT` uses one `daily_recovery.id` sequence value per posted day, also for days that already exist.
