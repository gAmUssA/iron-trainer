---
# iron-trainer-gpy6
title: iOS sync overwrites the oldest night with a partial one
status: completed
type: bug
priority: normal
created_at: 2026-12-26T20:37:43Z
updated_at: 2026-12-26T20:43:34Z
---

Epic: iron-trainer-f36g.

recentSamples(days:) cut its read at exactly now minus N days. A sync during the clock hours of that night's sleep read only the rest of it, posted it, and the server upsert replaced the full values.

- [x] Reproduce with failing tests through NightAssembler
- [x] Read from an earlier boundary and drop days before the first complete day
- [x] One full re-send after the update, to repair nights already damaged
- [x] Full iOS unit tests pass; tests fail without the fix

## Summary of Changes

- `SyncWindow` fixes the days a sync may post: today and the N calendar days before it. The read starts at the midnight before the oldest of them, and earlier records are dropped after assembly.
- `lastFullSyncKey` has a new name, so each install sends its 180-day history once after the update and repairs nights already overwritten.
- Tests compare every posted record with the one assembled from the whole history. 9 of the 10 fail on the old cutoff; the tenth covers dropped records.
- Follow-up: iron-trainer-g0tz (sleep split over two dates after long-distance travel).
