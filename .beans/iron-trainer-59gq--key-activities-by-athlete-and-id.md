---
# iron-trainer-59gq
title: Key activities by athlete and id
status: completed
type: task
created_at: 2026-12-27T01:39:31Z
updated_at: 2026-12-27T01:39:31Z
---

Two athletes can both have an activity with the same id, for example after a shared archive. Key `activities` by `(athlete_id, id)` so each of them stores their own. Follows iron-trainer-ucqi. ADR 0082.

- [x] Map every use of the activity id
- [x] Migration V15 and the entity key
- [x] Scope the lookups by athlete
- [x] Tests for sync, import, dedup, matching, compliance, the feed and concurrent inserts
- [x] Migration tests from V14, from a hand-applied baseline and on an empty database
- [x] Time and locks at 2,700, 12,000 and 100,000 rows
- [x] Boot the previous version on the new schema and go back
- [x] Full backend suite

## Summary of Changes

- V15 replaces the primary key of `activities` in one statement. No row is rewritten.
- `StravaSync.upsert`, `DedupService.persistDeviceNames` and the `raw_json` query of the activities feed filter by athlete.
- API responses are unchanged. The full suite passes (470 tests).
- The owner reviews and merges the pull request.
