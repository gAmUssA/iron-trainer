---
# iron-trainer-umgq
title: Match activities to workouts through a sport and day index
status: completed
type: task
priority: normal
created_at: 2026-12-27T01:14:25Z
updated_at: 2026-12-27T03:03:22Z
---

Reconcile parses the date of every same-sport activity again for every past workout, and the compliance step loads all activities a second time. Part of the 10x win hunt (epic iron-trainer-f36g).

- [x] Parse dates without an offset in one pass, same accepted and rejected input
- [x] Look up candidates by sport and day, same matches as the full scan
- [x] Load only the matched activities for the compliance summary
- [x] Tests: fixed and seeded cases against the full scan, Iso old against new
- [x] Measure reconcile and check-in at 0, 10 and 60 ms round trip


## Summary of Changes

- Reconcile groups the activities by sport and day once and looks at three days per workout. Matches, tie order, statuses and counts equal the full scan, which stays in the test tree as the reference.
- Reconcile and the check-in build the compliance summary from the matched activities instead of a second read of the whole history.
- Iso parses a value with or without an offset in one attempt and accepts and rejects the same text as before.
- Measured at 0, 10 and 60 ms round trip. A typical account gains about 35 ms per reconcile.
