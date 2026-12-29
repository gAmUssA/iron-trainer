# 0085: Bricks are first-class plan sessions

- Status: Accepted
- Date: 2026-12-29
- Extends: 0070 (plan rules)

## Context

The planner already treated `Brick` as a legal sport: the validator capped it at 4.5 hours,
reconcile matched a ride then a run, and export mapped it to the bike leg. The week template
never scheduled one. Peak-week focus text mentioned 70.3 bricks, but every generated week was
still Swim, Bike and Run. The week-replan prompt listed Brick as an allowed name and did not
ask for a brick or a progression toward race pace.

A 70.3 athlete needs bike-straight-into-run practice, and that practice should get closer to
race pacing as race day approaches. Race week, recovery weeks, the taper volume cut and the
last two easy days still have to hold (ADR 0070).

## Decision

- On a loading or taper week that is not recovery, Saturday's long ride becomes one Brick:
  bike, a two-minute open transition, then a run. Sunday's long run is shortened by that
  run-off so weekly hours stay close to the previous split. The week still has six sessions.
- The run off the bike lengthens and gets more specific: 10 minutes easy in base, 20 minutes
  at tempo in build, 30 minutes at 70.3 goal pace in peak, and 15 minutes at race pace in the
  first taper week. Peak and taper bike legs are tempo, the 70.3 effort.
- Recovery weeks keep a long ride and a long run. Race week has no brick. A brick that would
  fall in the last two days before the race becomes a short easy spin.
- Brick steps use bike power (or HR) and run pace (or HR). Distance is the run metres. TSS is
  the sum of the steps. The existing 4.5 hour brick cap still applies.
- The week-replan prompt asks for that progression. If the model omits a required brick, puts
  one on a recovery or race week, duplicates it, omits either leg or the open transition, gives inconsistent step durations, or places it outside the week or in the last two days, the week falls back to
  the template.
- ZWO export of a brick keeps the bike power steps and drops the transition and the run, so
  TrainingPeaks still gets a ride. FIT, ITW and matching stay on the existing Brick consumers.

## Alternatives considered

- **Leave bricks to the model only:** generate expands the template, so plans without a key
  would still have no bricks.
- **Add a seventh session:** weekly session count and same-day pairing would change for every
  consumer that assumed six.
- **Export the whole brick as a multi-sport FIT file:** Garmin, Zwift and the iOS helper
  already treat Brick as the bike leg. Changing that is a separate export change.

## Consequences

- Regenerating or refreshing future weeks replaces Saturday's long ride with a brick. Stored
  plans keep their old sessions until then.
- A brick's ZWO is the bike portion only. The run is in the plan description, FIT and ITW
  steps, not in the Zwift file.
- FIT and Apple Workouts still open a brick as cycling, including the run steps. That is the
  previous consumer contract.
- Race-simulation bricks are sustained race effort, not interval repeats. Interval limits in
  ADR 0070 still apply to the mid-week bike and run quality sessions.

## Implementation notes

- `PlanTemplate.trainingWeek` / `brickWorkout`, `PlanValidator.brickRulesHold`,
  `PlanAi.generateWeek`, `PlanResource.replanOneWeek`, `ZwoExport`.

## Verification

- Template tests cover progression, recovery, taper, race week and the last two days.
- Generate and replan tests cover the saved plan, prompt text, and LLM fallback.
- ZWO test checks that run and transition steps are omitted.
