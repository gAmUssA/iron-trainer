# 0087: Aerobic pace and session execution come from session averages

- Status: Accepted
- Date: 2026-12-29
- Bean: iron-trainer-rhqk
- Superseded in part: 0089 measures heart-rate drift from archive files

## Context

The Fitness tab did not show pace at a fixed heart rate, or whether sessions were done as planned.
The database stores one average per session for heart rate, pace and power. It stores no heart-rate
stream, no laps and no splits, so some of these questions have no answer today.

## Decision

`GET /api/metrics/execution-quality?days=` returns four sections. A section that cannot be answered
has `available: false` and a `reason`. A session that cannot be judged has the result `unknown` and a
`reason`. Neither is counted as a hit or a miss.

**Pace at a fixed heart rate**

- The band is the middle of the endurance zone (ADR 0013), 5 bpm either side. It uses the current
  threshold heart rate, or max heart rate without one, for the whole history.
- Only runs whose average is inside the band count, and their pace is not adjusted. Runs under 20
  minutes, on a treadmill, above 20 m of climb per km, or matched to a planned hard session are left out.
- A week's pace is total time over total distance. A week without such a run is a gap.
- The verdict uses the 12-week fit and the 1.5% limit of ADR 0011, on the full record (ADR 0017).

**Easy days.** A completed easy run or ride of the active plan is easy when its average heart rate is
at or below the top of the endurance zone. Heart rate decides. Pace only explains a run over the limit.

**Key sessions.** Tempo, threshold and VO2 sessions are compared with the average that their own steps
add up to, from every step at its low end to every step at its high end, plus 1%.

- Under 80% of the planned time is cut short. Over 125% is unknown.
- An average within 1% of the warm-up target or easier is unknown, because an easy session gives the
  same number. This covers most tempo sessions of the plan template, where the hard part is short.
- Swims are unknown, because their averages can include rest. So are bricks, treadmill runs,
  estimated power and steps without a pace or power target.

**Heart-rate drift** is always unavailable. The section only counts the sessions it would apply to:
runs of 75 minutes and rides of 2 hours.

## Alternatives considered

- Scaling every run's pace to one heart rate. It uses more runs but assumes a straight line between
  heart rate and speed, which would then be part of the trend.
- Comparing the stored intensity factor with planned TSS. The two use different scales: an easy run
  has a factor near 0.83 and is planned at 0.70, so an easy run could pass for a hard one.
- Estimating drift from average and max heart rate. Those say nothing about when the heart rate rose.
- Fetching Strava streams now. It needs storage, a rate-limited backfill and its own decision
  (bean iron-trainer-b4ir).
- Adding this to `/api/metrics/trends`. A separate endpoint and card can fail or change on their own.

## Consequences

- An average within range does not prove that each interval was done. The card says so.
- Unplanned intervals inside the heart-rate band still count as steady runs.
- Execution covers the active plan only, as compliance does. Replacing the plan restarts it.
- Changing the threshold heart rate moves the band and redraws the whole history.
- Nothing new is stored, so there is no migration.
- Drift needs in-session data. Whoever adds it replaces the `no_in_session_hr` reason.
