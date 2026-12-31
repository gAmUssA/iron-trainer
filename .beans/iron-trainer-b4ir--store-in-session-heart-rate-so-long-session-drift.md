---
# iron-trainer-b4ir
title: Store in-session heart rate so long-session drift can be measured
status: completed
type: feature
priority: normal
created_at: 2026-12-29T06:40:57Z
updated_at: 2026-12-31T07:00:22Z
parent: iron-trainer-udbc
---

The Fitness tab reports heart-rate drift as unavailable (ADR 0087), because only session averages are stored. Drift needs the start and the end of a session.

- [x] Decide the source: Strava activity streams (storage, rate-limited backfill, Strava terms) or the FIT/GPX/TCX files the archive import already reads
- [x] Decide what to store: whole streams or first-half and second-half heart rate, pace and power
- [x] Replace the no_in_session_hr reason in ExecutionQuality.hrDrift and the card
- [x] Migration V17, tests on real file formats, ADR 0089, UI check

## Summary of Changes

- Source: the FIT, GPX and TCX files the archive import already reads. No Strava stream calls and no backfill.
- Stored: one row per long run or ride in `activity_hr_drift` (V17), with heart rate and output of each half, or the reason they cannot be compared.
- `hr_drift` in `GET /api/metrics/execution-quality` and the Fitness card report steady, drifted and not judged sessions. `no_in_session_hr` is gone.
- Sessions stored earlier need a new archive import. Sessions that only came from a sync have no drift.
- Rules and limits: ADR 0089.
