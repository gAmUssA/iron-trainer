---
# iron-trainer-9keu
title: Load existing activities in batches during the Strava upsert
status: completed
type: task
priority: normal
created_at: 2026-12-26T13:56:26Z
updated_at: 2026-12-26T14:45:13Z
---

Part of epic iron-trainer-f36g.

StravaSync.upsert ran Activity.findById once per activity inside one transaction, so a 2,500-activity sync over a 24 ms link reached the 60 s transaction limit and failed.

- [x] Replace the per-activity lookup with a batched one
- [x] Tests: statement bound, mixed new/existing/repeated ids, id of another athlete, empty input
- [x] Show the statement bound failing with the fix reverted
- [x] Measure before and after on the local rig, including bad conditions
- [x] Full backend test suite green locally (347 tests)

## Summary of Changes

- `StravaSync.upsert` loads the stored rows with `id in (...)` in batches of 500 instead of one lookup per activity. The API sync and the export import share it.
- `StravaUpsertTest` bounds the statement count for 1,200 new and 1,200 stored activities and covers repeated ids, preserved fields, ids of another athlete and empty input. With the fix reverted the bound fails at 1,202 statements.
- Local rig, 24 ms per round trip, 2,500 activities: a full sync failed after about 64 s and now takes about 6.3 s; an import failed after about 60.6 s and now takes about 3.2 s.
- Not fixed here: a job whose database connection drops stays `running` until the app restarts, because the write of the failed status also fails. The same happens on main.
