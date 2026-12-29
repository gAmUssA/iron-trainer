---
# iron-trainer-b4ir
title: Store in-session heart rate so long-session drift can be measured
status: todo
type: feature
created_at: 2026-12-29T06:40:57Z
updated_at: 2026-12-29T06:40:57Z
parent: iron-trainer-udbc
---

The Fitness tab reports heart-rate drift as unavailable (ADR 0085), because only session averages are stored. Drift needs the start and the end of a session.

- [ ] Decide the source: Strava activity streams (storage, rate-limited backfill, Strava terms) or the FIT/GPX/TCX files the archive import already reads
- [ ] Decide what to store: whole streams or first-half and second-half heart rate, pace and power
- [ ] Replace the no_in_session_hr reason in ExecutionQuality.hrDrift and the card
