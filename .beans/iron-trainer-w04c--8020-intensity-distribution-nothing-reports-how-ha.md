---
# iron-trainer-w04c
title: 80/20 intensity distribution — nothing reports how hard training actually is
status: completed
type: feature
priority: normal
created_at: 2026-08-24T19:30:00Z
updated_at: 2026-12-29T06:40:01Z
---

CTL/ATL/TSB answer "how much"; nothing in the app answers "how hard, and how often".
An athlete can hold a textbook ramp rate and a healthy ACWR while training most of the
week in the threshold middle — the most common amateur 70.3 error, and currently
invisible on every chart we ship.

Two open-source AI coaches surveyed in `docs/research/ai-triathlon-coaches-landscape.md`
compute weekly polarised distribution. We do not.

## The scoping question that decides the whole shape

`Activity` stores **`avgHr` and `maxHr` only** — no HR streams, no time-in-zone
(verified: no `timeInZone` / `zoneMinutes` anywhere). `zones/HrZones.java` defines the
bands but nothing consumes them per activity.

So there are two very different jobs here, and the cheap one is probably the right one:

**A. Session-level classification — buildable from stored data today.**
Classify each session into easy / moderate / hard from `intensityFactor` (better
discriminator than `avgHr`, and already stored), then report the weekly split. This is
also close to how the polarisation literature actually classifies — by session intent,
not by minute. No new ingestion, no Strava rate-limit exposure.

**B. Minute-level time-in-zone — needs Strava streams.**
Per-activity stream fetches, new storage, and a rate-limited backfill for history.
More precise, considerably more machinery, and the precision may not change any
decision the athlete makes.

**Do A first and see whether B is ever missed.** Do not start with B because it sounds
more rigorous.

## Todo
- [x] Decide the easy/moderate/hard thresholds on IF, and write down the rationale
- [x] Weekly split on the Trends tab, with the target band shown for comparison
- [x] Flag sustained middle-heavy weeks in the readiness reasons, where the athlete
      will actually see it
- [x] Only then: evaluate whether minute-level (B) adds a decision anyone acts on


## Evidence

- Backend: `./mvnw -B test -Dquarkus.http.test-port=0`: 628 run, 0 failures, 0 errors, 0 skipped. The
  first run used the default port and stopped on "Port already bound: 8081", held by another process.
- Frontend: `npm run build` (type check, 12 tests, bundle) passes.
- UI, in `quarkus:dev` with seeded activities: split, target band, thin-data week, empty week, current
  week, tooltip, table, empty state, failed load and retry, light and dark, 1280 and 375 px wide.
- Readiness: the seeded athlete got a green call with "Too much middle: in the last 3 full weeks, 12 of
  18 sessions were moderate and 3 were easy." first, on the Today tab.

## Is minute-level (B) worth it?

Not now. The decision is "slow the easy days down", and A supports it. B mostly corrects interval
sessions, which A can read as moderate. Correct 80/20 training then reads as 20% moderate at most, half
of what the readiness reason needs. B costs one Strava stream request per activity, new storage and a
slow backfill. ADR 0086 says when to look again.

## Summary of Changes

- New `intensity` package: classifies each swim, bike or run from its stored IF, with separate cuts for
  power, run pace, swim pace and heart rate. `GET /api/metrics/intensity-distribution`.
- Default IFs and estimated watts are never put in a band. A week with too little data has no split.
- Readiness adds a reason after three full middle-heavy weeks in a row. It does not change the call.
- Fitness tab: the Intensity Distribution card, with the 75 to 85% easy target, replaces Intensity Mix.
  The Today banner lists every reason.
- Decisions and thresholds: ADR 0086, which supersedes item 4 of ADR 0011.
