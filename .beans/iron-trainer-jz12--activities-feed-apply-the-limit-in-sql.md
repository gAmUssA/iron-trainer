---
# iron-trainer-jz12
title: 'Activities feed: apply the limit in SQL'
status: completed
type: task
created_at: 2026-12-26T21:07:39Z
updated_at: 2026-12-26T21:07:39Z
---

Part of epic iron-trainer-f36g (performance and cost reduction). GET /api/activities loaded the whole history and cut it to `limit` in Java; 40 parallel requests for a 12,000-activity athlete ran a 512 MB heap out of memory.

- [x] Move the limit into SQL; keep order, total count, duplicates and negative limits
- [x] Tests: same JSON as cutting the whole history, page loads only its own rows, both checked against the old code
- [x] Measure athletes 2 and 3, 20/40/50 parallel requests, 60 ms round trip, 256 MB heap

## Summary of Changes

GET /api/activities sorts and limits in SQL and loads only the returned rows. Response bodies are identical, except that activities with exactly equal start dates now always come highest id first; before, their order depended on where Postgres stored the rows. With 12,000 activities and a 512 MB heap, 40 and 50 parallel requests ran out of memory before and all succeed now. No web or iOS code in this repo calls the endpoint.
