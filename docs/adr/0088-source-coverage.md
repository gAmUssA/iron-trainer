# 0088: Data coverage separates empty days from days nobody checked

- Status: Accepted
- Date: 2026-12-31
- Bean: iron-trainer-00ww

## Context

Several charts draw a line across days without data, so a gap looks like a value. Nothing in the app
said which days Strava, WHOOP or Apple Health had. An empty day also has several causes: a rest day,
a strap left off, or a sync that never ran. The database does not store which one it was.

## Decision

`GET /api/metrics/source-coverage?days=90&zone=Europe/Berlin` returns, for each source, a state for
every day. The window is 1 to 365 days. A card in Settings shows it, next to the sync controls.

| State | Meaning |
|---|---|
| `recorded` | The key values are stored |
| `partial` | Something is stored, and `missing` names what is not |
| `none` | Nothing is stored, although the source was read or has sent data since |
| `unchecked` | Nothing is stored, and no known sync covered the day |
| `before_start` | Before the source's first stored day |
| `today` | Still in progress, never judged |

No state claims that data was lost. The card says "no activity" for Strava, because a rest day and a
workout that was never uploaded look the same.

**What counts as checked**

- Strava: every day before the last successful sync, and every day up to the newest stored activity
  in the window. A sync reads on from the newest stored activity, so one sync closes earlier gaps. A
  weekly check-in counts when its own sync worked. An archive import does not count, because the
  export can be old.
- WHOOP: the days inside the window of a successful sync job, and the days between the first and last
  row from an export. The daily sync looks back three days, so a longer outage stays `unchecked`
  until a full re-sync.
- Apple Health: the days before the last push that stored data. A push does not say which days it
  covers, so this is the weakest of the three.

**Partial days**

- Strava: a session whose training load comes from its duration alone.
- WHOOP: no recovery score, no sleep, or no final strain. Strain of an open cycle is not final.
- Apple Health: no sleep, HRV or resting heart rate, the three readings that readiness uses.

**Last successful sync** is the newest of the successful jobs and the newest write to the source's own
rows. A later failure is returned as `failed_sync`, without its error text.

**Measured or derived.** Each source lists its values with a count. Measured means read from a
sensor, such as heart rate or power from a meter. Derived means estimated by a device or calculated,
such as sleep time, recovery score, strain, training load and VO2 max. Apple Health nights without
sleep stages are counted apart, because their hours can be time in bed.

## AI

This change sends nothing to the AI, and no prompt changes. A prompt that knew about gaps could stop
the planner from reading an empty week as rest. Three rules apply to whoever adds that:

- Strava coverage is derived from Strava data, so it falls under the decision in bean
  iron-trainer-k5d0 and must stay out of prompts.
- WHOOP and Apple Health gaps need their own decision about what is sent.
- `none` and `unchecked` must reach the prompt as unknown, never as rest or as a missed workout.

## Alternatives considered

- A table with one row per sync and the days it read. It would be exact for new syncs, but it says
  nothing about the past and adds a write to three paths. The job table already has most of it.
- Calling every empty day missing. It would report each rest day as a fault.
- Adding coverage to the existing metrics endpoints. A separate endpoint and card can fail alone.
- Breaking the chart lines at gaps. It changes many charts and needs its own decision.

## Consequences

- Nothing new is stored, so there is no migration.
- A Strava sync that ran outside a job and found nothing leaves no trace. Its days stay `unchecked`
  until the next sync that does.
- An activity uploaded late, with a date before the newest stored one, is only found by a full
  backfill. Until then its day is `none`.
- The browser sends its time zone, because the server's today can be another day.
- The charts still connect their lines across gaps.
