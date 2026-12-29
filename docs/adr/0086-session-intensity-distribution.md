# 0086: Weekly intensity distribution by session

- Status: Accepted
- Date: 2026-12-29
- Bean: iron-trainer-w04c
- Supersedes: item 4 (intensity mix) of ADR 0011. The rest of ADR 0011 stands.

## Context

CTL, ATL and TSB say how much an athlete trains. They do not say how hard. An athlete can keep a
safe ramp rate and still do most sessions at a moderate effort, which is the opposite of the
80/20 pattern reported for well-trained endurance athletes. Seiler and Kjerland
([2006](https://pubmed.ncbi.nlm.nih.gov/16430681/)) found about 75% of 318 sessions easy, 8% at
threshold and 17% hard.

The Fitness tab had an "Intensity Mix" chart of weekly hours in four IF bands. It had no target,
and it had two faults. It drew the default IF of 0.70, used when nothing was measured, as
"endurance". It also used the same bands for power, pace and heart rate, which are different scales.

We store one average intensity factor (IF) per activity and how it was found (`tss_method`). We do
not store heart rate or power over time.

Options:

- **A.** Classify each session from its stored IF.
- **B.** Fetch the Strava streams of every activity and count minutes in each zone.

## Decision

We do A. Each swim, bike or run counts once.

Thresholds. Easy is below the first number, hard starts at the second, moderate is between:

| IF comes from | Easy below | Hard from | Why |
|---|---|---|---|
| Bike power | 0.85 | 0.95 | TrainingPeaks lists [0.75 to 0.85 as endurance rides and 0.85 to 0.95 as tempo](https://www.trainingpeaks.com/learn/articles/normalized-power-intensity-factor-training-stress/). The old chart and the plan's TSS (tempo 0.85, threshold 0.98) agree. |
| Run pace | 0.89 | 0.96 | Between the plan's run paces: endurance up to 0.87 of threshold speed, tempo 0.91 to 0.94, threshold from 0.98. |
| Swim pace | 0.95 | 0.98 | Between the plan's swim paces: endurance up to 0.94 of CSS speed, tempo 0.95 to 0.98, threshold from 0.98. |
| Heart rate | 0.90 | 0.94 | Where Z3 and Z4 start in our own zones (ADR 0013). |

Missing data:

- A session has no usable intensity when its IF is a default (`duration`), comes from estimated
  watts (`power_estimated`), or is absent. It is counted and shown, never put in a band.
- A week has a split only with at least 3 classified sessions that are at least two thirds of its
  sessions. Other weeks report counts and `insufficient_data`.
- Strength, yoga and other sports are left out. They are not part of the 80/20 pattern.

Target: 80% easy, shown as a band from 75% to 85%, because one session is 10 to 20 points of a
normal week.

Readiness: a reason is added when each of the last three full weeks is at least 40% moderate.

- 40% is twice what 80/20 leaves for moderate and hard together. With two thirds coverage, moderate
  is still above 20% if every unclassified session was easy.
- Three weeks is one loading block, because the plan makes every fourth week a recovery week. The
  current week is not used. A week without a split ends the run, so missing data makes no claim.
- The reason never changes the call, which is about today. It comes first on a green call, because
  the iPhone app and the check-in story show only the first reason. On other calls it comes last.
  The web app now lists every reason.

API: `GET /api/metrics/intensity-distribution?weeks=12` (1 to 104), in its own `intensity` package.

## Is B worth building?

Not now. The decision an athlete can take from this is "slow the easy days down", and A already
supports it. B changes the answer mainly for interval sessions, whose average IF looks moderate.
An athlete who does 80% easy and 20% intervals reads as 20% moderate at worst, half of what the
readiness reason needs. B costs one stream request per activity against the Strava limits, new
storage and a slow backfill.

Look at B again if athletes report that the reason fired on weeks of correct interval training, or
if the plan starts to prescribe minutes per zone.

## Consequences

- The split answers "how many sessions", not "how many hours". The hours chart is gone from the web
  app. `insights.intensity_weeks` stays in the `/trends` response for other clients.
- An interval session with long recoveries can count as moderate, and a tempo ride with a long
  warm-up can count as easy. The card says so for intervals.
- IF is recomputed from the current thresholds, so a new FTP can move past sessions between bands.
  Wrong thresholds give a wrong split.
- Run pace ignores hills, and rides without normalized power use average power. Both read low.
- The run and swim cuts follow the plan's paces. If those change, review this table.
- iPhone users see the reason only on green days.
