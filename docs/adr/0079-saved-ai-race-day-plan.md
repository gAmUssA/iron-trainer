# 0079: The Nutrition tab reuses the last AI race-day plan

- Status: Accepted
- Date: 2026-12-26

## Context

`POST /api/nutrition/race-day/regenerate` pays the model for an adapted race-day plan. The
result lived only in the job row and in page state, so leaving the tab lost it and the next
click waited and paid again.

Options considered:

- A new table or athlete column. This needs a migration and a second copy of data that the job
  row already holds.
- The browser's storage. This keeps health data on the device, does not follow the athlete to
  another browser, and cannot see that a threshold changed.
- The athlete's own job rows (ADR 0015, 0029). They are already scoped to the athlete, deleted
  with the athlete, and never pruned.

## Decision

- An AI result carries two new fields: `generated_at` and `inputs_hash`. Deterministic fallbacks
  carry neither.
- `GET /api/nutrition/race-day` returns the newest succeeded `nutrition_regen` result of the
  current athlete whose hash equals the hash of the current inputs. Otherwise it returns the
  deterministic plan, as before. It never calls the model.
- The hash covers the profile sent to the model, the race and its cut-offs, the projected splits,
  the deterministic plan, the model name and `SavedRaceDay.RULES_VERSION`. A change to any of
  them hides the saved plan.
- `current_ctl` is left out. It moves every day and sets no fueling amount.
- An explicit regenerate always calls the model. A failed call never replaces a saved plan.
- Rows without the hash, or with an unexpected shape, are ignored.

## Consequences

- The tab shows the paid plan again at once, on any browser, with the time it was made.
- The read costs one more statement.
- A new long outdoor ride changes the projected bike split, so it hides the saved plan. The
  amounts depend on that split.
- Anyone who changes the `NutritionAi` prompt or the safety clamps must raise `RULES_VERSION`.
  A test fails when the prompt changes without it. Nothing checks the clamps.
- Pruning `job` rows in the future must keep the newest AI `nutrition_regen` row per athlete, or
  accept that the saved plan disappears.
- A regenerate without `?async=1` writes no job row, so its result is not saved. The web app
  always uses the job.
