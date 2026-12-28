---
# iron-trainer-s6f5
title: Two re-plans at once store a week's sessions twice
status: completed
type: bug
priority: normal
created_at: 2026-12-28T23:15:17Z
updated_at: 2026-12-28T23:27:57Z
---

Two check-ins or reconciles at the same moment both delete the week, then both insert it. The second delete cannot see rows the first one added after it started, so both sets stay.

- [x] Reproduce with a test: two writers left both `first` and `second`
- [x] Lock the plan row before the delete, so writers of one plan take turns
- [x] Full backend suite

## Summary of Changes

`PlannedWorkoutBatch` locks the plan row before it deletes a range. The second writer waits, sees the first one's rows and replaces them. This covers replan-week, reconcile, the weekly check-in and the target refresh. It costs one more database trip per save. Rows already stored twice are not cleaned up; the next re-plan of that week replaces them.
