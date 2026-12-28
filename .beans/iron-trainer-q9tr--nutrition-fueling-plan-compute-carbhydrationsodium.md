---
# iron-trainer-q9tr
title: 'Nutrition & fueling plan: compute carb/hydration/sodium targets + gel timeline'
status: completed
type: feature
priority: normal
created_at: 2026-07-21T15:38:39Z
updated_at: 2026-12-24T05:21:38Z
---

Compute per-workout and race-day carbohydrate, hydration and sodium targets from body weight + session duration/intensity; translate to approximate gel counts + a fueling timeline. Research-backed plan (Jeukendrup/ACSM/NATA/Burke) preserved at docs/planning/nutrition-fueling-plan.md (rescued from the abandoned feature/nutrition-plan worktree). Draft — not yet scheduled.

## Summary of Changes

Validated 2026-12-24. Shipped in the nutrition package: carbohydrate, fluid and sodium targets from body weight, duration and sweat rate, gel counts, a race-day timeline, and a fueling note on each planned workout (PlanResource `_apply_fueling`).
