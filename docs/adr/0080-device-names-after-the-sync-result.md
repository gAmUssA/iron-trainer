# 0080: A background Strava sync reports before it knows the device names

- Status: Accepted
- Date: 2026-12-26

## Context

When one workout is recorded by two devices, the device name decides which recording is kept.
Strava gives the name only in the detail of one activity, so a sync asks up to 200 times, one
call after another. It did this before it reported a result. A first sync with 100 double
recordings spent most of its time there. An activity without a device name is asked for again on
every sync.

Options considered:

- Ask for several names at once. This changes how fast we use Strava's rate limit, which we have
  not tested.
- Remember that Strava has no name for an activity. This helps repeated syncs, not the first one.
- Ask for the names after the result.

## Decision

- `POST /api/strava/sync?async=1` marks duplicates with the names already stored and reports.
  `device_remaining` counts the recordings whose name is still missing at that moment.
- If any are missing, the sync submits a `dedup` job before it ends. The job makes the same calls
  in the same order, up to 200, and has the result shape of `POST /api/strava/dedup`. The kind is
  not new, so every reader of jobs already knows it, and a user who presses "Re-run de-dup"
  meanwhile joins it.
- When a name changes which recording is kept, the job updates the duplicate marks, the fitness
  series and the planned workouts that were matched to the dropped recording. If the sync had
  inferred the thresholds, the job infers them again, unless the athlete edited one of them.
- When no name changes anything, the job writes the names and nothing else.
- The weekly check-in and a sync without `async=1` still wait for the names. The check-in matches
  workouts to activities in its next step, and the other caller gets only one response.
- Sync, archive import and dedup take one PostgreSQL advisory lock per athlete for each write
  transaction. The follow-up makes it likely that two of them overlap.

## Consequences

- For the time of the lookups the app can show the other recording of a double, and thresholds and
  fitness values that follow from it. The Settings page refreshes when the job ends.
- A sync that stores new activities while the job runs makes the job go round once more, so one
  sync still means at most 200 calls.
- A restart during the lookups fails the job and loses the names of that round, as it lost the
  whole sync before. The next sync asks again. Thresholds inferred without the names then stay.
- New code that rewrites an athlete's activities and fitness series together should take the same
  lock before its first read.
