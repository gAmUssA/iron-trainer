---
# iron-trainer-rhqk
title: 'Trends: aerobic efficiency chart + execution-quality insights'
status: completed
type: feature
priority: normal
created_at: 2026-07-14T20:11:12Z
updated_at: 2026-12-29T07:17:13Z
parent: iron-trainer-udbc
---

As an athlete I want to see my pace at a fixed heart rate trending over weeks (aerobic base signal), plus execution-quality insights: were easy days actually easy (HR vs pace), HR drift late in long sessions, key-session intent hit or missed.

## Todo

- [x] Weekly pace at a fixed heart rate, from session summaries
- [x] Easy-day check: heart rate against the easy limit, pace as context
- [x] Key-session check: average pace or power against the range of the planned steps
- [x] Heart-rate drift: explicit unavailable state (only averages are stored)
- [x] Separate API module and component on the Fitness tab
- [x] ADR, README, tests, UI check

## Summary of Changes

- GET /api/metrics/execution-quality returns weekly run pace at a fixed heart rate, easy-day and key-session checks, and heart-rate drift as unavailable. Rules and limits: ADR 0087.
- Two new cards on the Fitness tab, with their own API module, text module and stylesheet.
- Sessions that averages cannot judge are shown as not judged, with the reason. That includes swims and most tempo sessions of the plan template.
- Drift needs in-session heart rate, which is not stored. Follow-up: iron-trainer-b4ir.
- Paces no longer round to :60, for example 7:60/mi.

- The combined suite covers generated bricks as ungraded mixed sessions. All 657 backend and 19 frontend tests passed.
