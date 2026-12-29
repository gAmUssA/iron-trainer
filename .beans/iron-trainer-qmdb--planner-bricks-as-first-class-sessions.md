---
# iron-trainer-qmdb
title: 'Planner: bricks as first-class sessions'
status: completed
type: task
priority: normal
created_at: 2026-07-14T20:11:12Z
updated_at: 2026-12-29T06:40:54Z
parent: iron-trainer-9gjv
---

Ensure the AI planner explicitly schedules brick sessions (bike straight into run) that progress toward a race-simulation brick at goal pacing near race day. Verify current planner prompt behavior first; likely a prompt + session-type change.


## Verification of current planner (before change)

- Deterministic `PlanTemplate.trainingWeek` schedules Swim/Bike/Run only. Peak focus text mentions bricks, but no week expands a Brick session.
- `POST /api/plan/generate` expands every week with the template, so generated plans never contain bricks.
- Week replan may ask the model for sport Brick, but the prompt only lists Brick as an allowed name. It does not require a brick or a progression toward race pace.
- Consumers already accept sport `Brick`: validator cap 4.5 h, reconcile Bike then Run, ZWO/FIT/iOS as the bike leg, web badge BRICK.

## Tasks

- [x] Verify current planner behavior and prompt
- [x] Make bricks first-class in the template with progression to a race-sim brick
- [x] Update the week prompt and keep LLM fallbacks
- [x] Respect taper, race-week and session-cap constraints
- [x] Keep export and matching consumers compatible
- [x] Tests for generated plans, validation, prompt and fallbacks
- [x] ADR, docs, bean summary
- [x] Checks, commit, push, open PR


## Summary of Changes

- Saturday long rides on loading and taper weeks are now Brick sessions: bike, a 2-minute transition, then a run. The run grows from 10 min easy in base to 30 min at 70.3 goal pace in peak.
- Recovery weeks, race week and the last two days before the race stay without bricks. Session count stays at six.
- The week-replan prompt asks for that progression. A model week that skips or misplaces a brick falls back to the template.
- ZWO export of a brick keeps the bike power steps. ADR 0085 records the rule.
- Full backend suite passed 597 tests after adding regression coverage for duplicate, empty, reversed and out-of-week bricks.

PR: https://github.com/gAmUssA/iron-trainer/pull/198
