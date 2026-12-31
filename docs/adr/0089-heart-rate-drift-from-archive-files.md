# 0089: Heart-rate drift comes from the archive files

- Status: Accepted
- Date: 2026-12-31
- Bean: iron-trainer-b4ir
- Supersedes: the heart-rate drift section of 0087

## Context

Drift compares the second half of a long session with the first. Only session averages were stored,
so ADR 0087 always reported it as unavailable. The Strava archive import (ADR 0039) already opens the
FIT, GPX or TCX file of each activity and throws the readings away after averaging them.

## Decision

**Source.** The archive import measures drift from the file it already reads. A Strava sync does not.

**Storage.** `activity_hr_drift` (V17) holds one row per long run or ride: average heart rate and
output of each half, the moving time of the file, and `schema_version`. When the halves cannot be
compared the row holds a reason and no numbers. The readings themselves are not stored.

- The key is athlete and activity id. The row is deleted with its activity, so a prune or a Strava
  disconnect removes it too.
- `StravaSync.importArchive` is the only writer. Importing again replaces the row. An import without
  the file, or a sync, leaves it alone.
- Readers skip a row of another version, as if the file had not been imported. Changing a
  measuring rule means raising `SessionHalves.VERSION`, and athletes then import again.

**Measuring** (`SessionHalves`)

- Runs of 75 minutes and rides of 2 hours. Output is speed for a run and power for a ride.
- The first 10 and last 5 minutes of moving time are left out. The rest is split in half by moving time.
- Standing still for 10 seconds, or a step of over 15 seconds without distance, is a pause and not
  part of either half. A longer step in which the distance went on is lost data and counts as missing.
- Repeated timestamps are joined. Readings that go back in time are dropped.
- There is no result when a half has heart rate and output for under 90% of its time, when pauses are
  over 10% of the compared time, or when output differs by over 10% between the halves.
- A run file without positions is a treadmill run, whose distance is an estimate.

**Reporting.** Drift is the loss of output per heartbeat, in percent. Up to 5% is steady. These are
decided when the report is read, because they can change after the import:

- Duplicates are left out, so each session counts once, by the recording that is kept.
- Not judged: planned hard sessions, hilly runs, estimated power, and a file whose moving time differs
  from the activity by over 10% (a shared multisport file, or an activity cropped later).
- A section without a result says `no_sessions`, `no_session_files` or `no_comparable_sessions`.

## Alternatives considered

- Strava activity streams. They would cover synced sessions, but cost one rate-limited request per
  session, a backfill, and a review of how long Strava allows the data to be kept.
- Storing all readings. Rules could then change without a new import, at thousands of values per session.
- Columns on `activities`. Every bulk read of that table would load them.
- Comparing heart rate alone. A faster second half would look like drift.
- Filling old sessions from average and maximum heart rate. Those do not say when heart rate rose.

## Consequences

- Sessions stored before this change have no drift until the athlete imports an archive again. There
  is no backfill. Athletes who only sync see how many long sessions they have and how to add the files.
- A borrowed file is never used: when the kept recording has no file, its duplicate's file is ignored.
- Heat, wind and a net climb under the hill limit also change output per heartbeat. The card names
  heat and wind.
- Intervals spread evenly over both halves pass the effort check unless the plan marks them as hard.
- The 5, 10 and 90 percent limits are rules of thumb, not fitted to this app's data.
- V17 only adds a table. It waits at most 10 seconds for its lock on `activities`.
- To go back to a version before V17, run `DROP TABLE activity_hr_drift` and delete version 17 from
  `flyway_schema_history`. The way back in ADR 0082 needs this first, because the table refers to the
  key that V15 made.
