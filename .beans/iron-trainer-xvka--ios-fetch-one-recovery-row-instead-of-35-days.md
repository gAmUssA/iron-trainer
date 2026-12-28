---
# iron-trainer-xvka
title: 'iOS: fetch one recovery row instead of 35 days'
status: completed
type: task
priority: normal
created_at: 2026-12-26T14:02:02Z
updated_at: 2026-12-26T14:05:04Z
---

Part of epic iron-trainer-f36g (performance and cost reduction).

`PlanNetworkSource.latestRecovery()` calls `GET /api/health/recovery`, which returns 35 rows by default, and reads only the newest. The server's `days` parameter is a row limit over `order by date desc`, so `days=1` returns the same newest row.

- [x] Confirm `days=1` returns the newest row, not today only
- [x] Pass `days=1` in `latestRecovery()`
- [x] Test the request URL and the decoded row
- [x] Measure response size before and after against a local backend
- [x] Run the iOS unit tests

## Summary of Changes

- `latestRecovery()` now requests `/api/health/recovery?days=1`. The server reads `days` as a row limit over `order by date desc` (`HealthResource.recovery`), so the one row returned is the newest stored row whatever its date.
- Added `ios/IronTrainerTests/LatestRecoveryTests.swift`: request URL, decoded row, empty list and server error.
- Measured against a local dev backend seeded with 40 days through `/api/health/ingest`: 17125 bytes (35 rows) before, 499 bytes (1 row) after, newest row identical. The newest seeded row was 16 days old, which shows `days=1` is not a today-only window.
- iOS unit tests: 50 executed, 0 failures on an iPhone 17 simulator. The new URL test fails with the change reverted.
