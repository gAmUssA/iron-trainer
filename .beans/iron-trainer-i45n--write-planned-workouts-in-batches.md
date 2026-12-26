---
# iron-trainer-i45n
title: Write planned workouts in batches
status: completed
type: task
priority: normal
created_at: 2026-12-26T18:47:13Z
updated_at: 2026-12-26T19:39:39Z
---

Epic: iron-trainer-f36g. PlannedWorkout has a database-generated id, so Hibernate sends one INSERT per workout, and refreshFuture sends one DELETE per week. A 221-workout plan costs 230 to 277 round trips (6.5 to 8.1 s at 24 ms).

- [x] Write all rows of one save with JDBC batches, same transaction, same order
- [x] Test that every entity column is written
- [x] Test statement bound, rollback and overlapping weeks
- [x] Compare stored rows between old and new code
- [x] Measure before and after, and the bad conditions

## Summary of Changes

- `PlannedWorkoutBatch` sends the deletes and the inserts as two JDBC batches in the caller's transaction. `saveAll` and `replaceWeek` use it, and `replaceWeeks` is new.
- `PlanTargets.refreshFuture` collects all future weeks and replaces them in one call.
- At 24 ms per round trip, a 155-workout plan went from 164 to 10 trips for generate. A 52-week plan (314 workouts) went from 323 to 10.
- Stored rows matched the old code after each action, except where the reconcile defect below appeared.

## Defects seen, not fixed here

- Two plan generations at the same time can leave two active plans. The old code does it too.
- Two profile saves at the same time: one fails with 500 on a duplicate `metrics_daily` key. The old code does it too.
- `POST /api/plan/reconcile` sometimes marks completed workouts as skipped for a few calls, with the same input, on the JVM build (Temurin 25.0.5.1). The old code does it too. Cause unknown.
- `JobRunnerTest.virtualThreadJobReachesSucceeded` can fail: `QuarkusTransaction` wraps the assertion error, so Awaitility does not retry.
