---
# iron-trainer-hvzl
title: Fix race week, intervals and volume in the plan template
status: completed
type: bug
priority: high
created_at: 2026-12-24T05:08:00Z
updated_at: 2026-12-24T05:08:00Z
---

Findings 1 to 5 of iron-trainer-f3hw. Needed before the Ohrid plan is generated. Approved by the owner on 2026-12-24.

- [x] Race week counts back from race day; nothing on or after it
- [x] Hard sessions are repeats with recoveries
- [x] Volume climbs to 1.25 times the weekly target instead of doubling
- [x] Week totals come from the sessions
- [x] Invalid and past race dates are refused

## Summary of Changes

Rules are in ADR 0070. Existing plans are untouched until they are regenerated or refreshed.
