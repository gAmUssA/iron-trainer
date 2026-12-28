---
# iron-trainer-lieb
title: Compare only nearby activities in the Strava duplicate scan
status: completed
type: task
priority: normal
created_at: 2026-12-26T19:11:10Z
updated_at: 2026-12-26T20:12:17Z
---

Part of epic iron-trainer-f36g (10x Win Hunt).

`Dedup.clusterDuplicates` compares every activity with every member of every cluster and parses both start dates each time. A sync runs it twice. 12,000 activities take about 12 s per dedup request.

- [x] Parse each start once; look up only same-sport activities in neighbouring 20-minute windows
- [x] Compare with the all-pairs reference on fixed and seeded generated cases; bound the comparisons
- [x] Show the tests fail with the old scan and with broken variants
- [x] Measure before and after, including bad conditions

## Summary of Changes

- `Dedup.clusterDuplicates` parses each start once and compares an activity only with same-sport activities in its own and the two neighbouring 20-minute windows. The lowest matching cluster index still wins, so clusters, order, members and primary are the same.
- The lookup is by parsed time, so no fallback is needed when the text sort is not in time order.
- One difference: a start year more than 292 years from another of the same sport used to fail the scan with an overflow. It now just does not match.
- Dedup request at 24 ms per round trip (median of 7): 2,500 activities 0.84 s to 0.26 s, 12,000 activities 14.2 s to 0.42 s, 200 activities unchanged at 0.16 s.
- Still quadratic, with cheaper comparisons: thousands of activities at the same instant with lengths that do not match.
