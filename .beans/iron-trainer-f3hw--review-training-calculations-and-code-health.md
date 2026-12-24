---
# iron-trainer-f3hw
title: Review training calculations and code health
status: completed
type: task
priority: high
created_at: 2026-12-24T05:08:00Z
updated_at: 2026-12-24T05:08:19Z
---

Review of the training calculations and general code health, 2026-12-24. Findings only; no calculation was changed. "Reproduced" means observed on a local build with 200 days of synthetic data. "Read" means found in code and not run.

## Fix before generating the Ohrid plan

1. **Race day has a 75-minute long run.** Race week uses the normal weekly template, so Sunday 2027-06-20 gets "Long run" and the day before gets a 134-minute ride. Reproduced. `PlanTemplate.expandWeek`
2. **"Bike intervals" is one unbroken block.** In build weeks it is 108 minutes at 95 to 105% of FTP. Reproduced. `PlanTemplate.buildSteps`
3. **The plan doubles volume.** From 8 h/week it grows 6% per loading week until the 16 h ceiling, then holds there for most of the last 10 weeks. Reproduced. `PlanTemplate.buildSeason`
4. **Week totals and sessions disagree.** The plan shows 16 h where the sessions add up to 13.5 h. Weekly TSS targets are not updated after hours are clamped. Reproduced.
5. **Bad race dates are accepted.** A past date gives a 4-week plan. An invalid date is saved with 200 and then plan generation returns 500. Reproduced.

## Wrong or misleading advice

6. **Missing data reads as rest.** After a hard block and five days without sync, readiness said "You're fresh" and "GO HARD" with a load ratio of 0.44. Reproduced. Overlaps iron-trainer-00ww. `Readiness.compute`
7. **Form is one day old.** The readiness call uses yesterday's TSB, which already excludes yesterday's workout. It showed -7.4 where the value entering today was +4.9. Reproduced. `Metrics.performanceManagement`, `Readiness.compute`
8. **The fitness projection has no limits.** It extends a 4-week trend for 25 weeks and projected a race-day CTL of -63.6. Reproduced. `Insights.ctlTrajectory`
9. **Estimated power counts as measured.** A ride without a power meter scored 37.5 TSS from Strava's estimate; its heart rate gives about 141. `has_power_meter` is stored but only deduplication uses it. Reproduced. `Metrics.intensityFactor`

## Accuracy

10. Indoor ride speed feeds the race bike projection, because virtual rides count as Bike. Read.
11. Strength and yoga add to CTL, at 49 TSS/h when there is no heart rate. Read.
12. Swim TSS squares intensity; the usual sTSS formula cubes it. Read.
13. Race swim and run factors (1.06 and 1.10) are the same for 70.3 and 140.6. Read.
14. Estimated thresholds use whole-session averages, including 0.95 x whole-ride power for FTP. Read.
15. "Best 40 min power" is the average of any ride over 40 minutes. Read.
16. Heart-rate zones leave small gaps, for example 145 to 147 bpm. Seen in Settings.
17. "Today" is the server's date in some places and UTC in others. Read.

## General code health

18. The Strava redirect default still points at port 8000, the old FastAPI port. Read.
19. The AI planner is pinned to `claude-sonnet-4-6`, an older model. Read.
20. CI does not build the production Dockerfile (iron-trainer-6gcc) and there are no security headers (iron-trainer-04cc).
21. The frontend has no tests and ships as one bundle of about 870 kB.

- [x] Read the calculation code
- [x] Reproduce the high-impact findings
- [x] Rank and record them

## Summary of Changes

Findings recorded. The plan fixes are tracked in iron-trainer-hvzl. The UI audit is in anti-slop/audit-001-2026-12-24.md.
