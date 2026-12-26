---
# iron-trainer-6gzm
title: Show the saved AI race-day plan when the Nutrition tab opens
status: completed
type: task
priority: normal
created_at: 2026-12-26T20:28:05Z
updated_at: 2026-12-26T21:14:36Z
---

Part of epic iron-trainer-f36g (10x Win Hunt).

The adapted race-day plan is paid for and then lost: it lives only in the job row and in page state, so
returning to the Nutrition tab shows the deterministic plan and the next click pays again.

## Todo
- [x] Stamp AI results with an inputs hash and the time they were made
- [x] GET /api/nutrition/race-day serves the newest matching job result
- [x] Web shows when the plan was made
- [x] Tests: reuse, each staleness trigger, regenerate, failed AI, other athlete, malformed old row
- [x] ADR 0079
- [x] Measure before and after, and the bad conditions

## Summary of Changes
- AI race-day results carry `generated_at` and `inputs_hash`; `GET /api/nutrition/race-day` serves the
  newest succeeded job result whose hash matches the current inputs (ADR 0079). No migration.
- The web Nutrition tab shows when the plan was made.
- Measured with a fake model at an assumed 1.5 s to first token and 70 tokens/s, 5 runs: returning to
  the tab shows the AI plan in 197 ms instead of 27.3 s, with 1 model call instead of 2.
- The read costs one more database round trip: 121 to 144 ms with nothing saved, at 24 ms per trip.
