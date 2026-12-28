---
# iron-trainer-errg
title: 'Health ingest: spare ids and stop early in an outage'
status: completed
type: bug
priority: normal
created_at: 2026-12-26T19:27:18Z
updated_at: 2026-12-26T19:29:55Z
---

Follow-up to iron-trainer-5fft (PR #162), epic iron-trainer-f36g.

- [x] Reuse the id of a stored day, so only new days use a daily_recovery id
- [x] Retry the whole write after a lost connection; stop when no connection can be opened
- [x] One bad day still costs only itself
- [x] Tests for both directions, each shown failing without its part of the fix
- [x] Measure against main

## Summary of Changes

- The upsert joins the stored days and reuses their id: 10 repeated posts of 7 days used 0 ids instead of 70.
- A lost connection repeats the whole write, at most once per connection the pool can hold. When no connection can be opened, the ingest stops: 3.5 s instead of 180.6 s for 180 days.
- A restart that kills every pooled connection stores all 180 days instead of 173.
- Normal posts still cost 4 round trips.
