---
# iron-trainer-dewz
title: Look up Strava device names after the sync result
status: completed
type: task
priority: normal
created_at: 2026-12-27T01:04:41Z
updated_at: 2026-12-27T02:28:24Z
---

Part of epic iron-trainer-f36g.

A Strava sync looks up device names for double recordings, up to 200 calls one after another, before it reports a result. Report the result with the names already stored, then look the names up in a follow-up `dedup` job.

- [x] Follow-up job: lookups, re-mark, thresholds, workout matches
- [x] Check-in and synchronous sync keep today's order
- [x] One writer at a time per athlete for sync, import and dedup
- [x] Tests, each shown failing without the change
- [x] Before and after measurements, bad conditions, final-state comparison
- [x] ADR

## Summary of Changes

- `POST /api/strava/sync?async=1` reports with the device names already stored. If double recordings lack a name, it submits a `dedup` job that makes the same lookups, up to 200, and corrects the duplicate marks, fitness series, inferred thresholds and workout matches that a name changes.
- The check-in and a sync without `async=1` still wait for the names.
- Sync, import and dedup take one advisory lock per athlete for each write transaction.
- First sync with 100 double recordings, 200 ms per Strava call: 47.1 s to 6.6 s. Sync with nothing new and 200 nameless recordings, 80 ms per call: 16.8 s to 0.5 s. The stored state after the follow-up is identical.
- ADR 0080. The full backend suite passes (478 tests).
