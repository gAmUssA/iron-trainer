# 0070: Training load and plan rules

- Status: Accepted
- Date: 2026-12-24

## Context

The load, readiness and plan code was a line-by-line port of the retired Python service, and
its tests pinned that output. A review (bean f3hw) found results that were wrong for the
athlete: a long run on race day, 108 unbroken minutes at threshold, volume doubling to 16
hours, estimated watts treated as measured, and missing days treated as rest.

## Decision

Plan:

- Nothing is scheduled on or after race day. Race week counts back from the race, no session is
  longer than an hour, and the last two days are easy and at most 30 minutes.
- Tempo and threshold sessions are repeats with recoveries, up to a fixed time at intensity.
- Loading weeks climb evenly to 1.25 times the athlete's weekly-hours target, at most 6% a week.
- A session's TSS is the sum of its steps. A week's totals are the sum of its sessions.
- Race dates must be real. A plan needs a race that has not passed.

Load and form:

- Estimated power (`has_power_meter = 0`) is used only when there is no heart rate. It never
  sets FTP, personal records or the race projection. An unknown source counts as measured.
- Swim load from pace uses the cube of intensity. Other load uses the square.
- Activities outside swim, bike and run without heart rate count 25 TSS an hour, not 49.
- Readiness uses the form after yesterday's training. With no data for more than two days it
  gives no call.
- Projected CTL approaches the average daily load of the last 28 days.
- Threshold estimates scale a session average to one hour: the full 5% (power) or 4% (pace) at
  20 minutes, nothing from 60 minutes.
- A full-distance race is projected at easier swim and run paces than a 70.3.
- Indoor rides are left out of the race bike speed (`activities.indoor`, migration V14).
- "Today" is the server's local date everywhere. Set `TZ` to the athlete's timezone.

## Consequences

- Stored TSS changes at the next sync or profile change, so CTL, ATL and TSB move for past days
  too. Swims, strength work and rides without a power meter move most.
- An existing plan keeps its sessions until it is regenerated or its targets are refreshed.
- Rides stored before V14 are recognised as indoor by device or name only. The rest stay unknown
  and count as outdoor until Strava sends them again.
- The repeat lengths, the 1.25 peak and the full-distance factors (1.10 swim, 1.20 run) are
  coaching defaults, not measurements of this athlete.
