---
# iron-trainer-81nc
title: Fix load, readiness and projection calculations
status: completed
type: bug
created_at: 2026-12-24T06:01:03Z
updated_at: 2026-12-24T06:01:03Z
---

Findings 6 to 18 of iron-trainer-f3hw. Rules are recorded in ADR 0070.

- [x] 6, 7: readiness refuses stale data and uses the form after yesterday's training
- [x] 8: fitness projection approaches the recent daily load
- [x] 9, 15: estimated power is used last, and never for FTP or records
- [x] 10: indoor rides left out of the race bike speed (migration V14)
- [x] 11, 12: lower default for other activities; swim load cubed
- [x] 13, 14: race factors per distance; thresholds scaled to one hour
- [x] 16, 17, 18: zone gaps, one "today", Strava redirect port

## Summary of Changes

Rules are in ADR 0070. Finding 19 (default AI model) stays configurable through ANTHROPIC_MODEL.
Findings 20 and 21 are not calculations and stay open.
