---
# iron-trainer-txiu
title: 'Admin user list: count activities and jobs with grouped queries'
status: completed
type: task
created_at: 2026-12-26T20:27:55Z
updated_at: 2026-12-26T20:27:55Z
---

Part of epic iron-trainer-f36g (performance and cost reduction). GET /api/admin/users ran three COUNT queries per user.

- [x] Replace per-user counts with two grouped queries, same JSON, order and values
- [x] Tests: equality with the per-user counts on mixed data, flat statement count, both checked against the old code
- [x] Measure before and after with 3, 53 and 503 users, at 24 and 60 ms round trip, and with a 256 MB heap

## Summary of Changes

GET /api/admin/users now reads athletes, activity counts and job counts in three queries, whatever the number of users. The JSON is byte-identical to the per-user counts, users without rows included. At 24 ms round trip, 53 users went from 4,324 ms to 118 ms (161 to 4 trips) and 503 users from 47.7 s to 128 ms (1,511 to 4 trips). Only the operator opens this page and production has 3 athletes, so the gain there is about 0.2 s per load.
