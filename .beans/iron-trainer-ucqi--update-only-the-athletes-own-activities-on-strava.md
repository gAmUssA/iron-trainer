---
# iron-trainer-ucqi
title: Update only the athlete's own activities on Strava upsert
status: completed
type: bug
priority: normal
created_at: 2026-12-27T00:48:45Z
updated_at: 2026-12-27T00:49:00Z
---

A Strava sync or archive import writes only rows that belong to the athlete it runs for. Other rows are left as they are and the rest of the batch is stored.

- [x] Scope the upsert, keep one lookup per 500 ids
- [x] Log one count-only line when rows are skipped
- [x] Tests for upsert, import, sync and lookup boundaries
- [x] Full backend suite

## Summary of Changes

- `StravaSync.upsert` updates a stored activity only when it belongs to the athlete being synced. Others are skipped and the rest of the batch is stored.
- The lookup is still one query per 500 ids. Response fields and counts keep their meaning: `upserted` is the number of distinct activities in the input.
- Skipped rows produce one WARN line with the count.
- Tests cover the upsert, a mixed 1,200-activity batch across lookup boundaries, an archive import over HTTP, a sync against a stub Strava, and the log line. The full suite passes (462 tests).
