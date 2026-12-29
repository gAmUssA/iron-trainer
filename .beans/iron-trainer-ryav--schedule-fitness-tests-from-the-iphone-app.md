---
# iron-trainer-ryav
title: Schedule fitness tests from the iPhone app
status: in-progress
type: feature
created_at: 2026-12-29T18:34:32Z
updated_at: 2026-12-29T18:34:32Z
---

Scheduling an FTP, LTHR or CSS test is only possible in the web app. The iPhone app should offer it too.

- [x] List the tests with due state and last test date
- [x] Pick a date and add the test to the plan
- [x] Show the test in the plan straight away
- [x] Keep scheduled tests when a week is re-planned
- [x] Unit tests
- [x] Check in the simulator

## Summary of Changes

- Today has a "Schedule a fitness test" button. It lists the FTP, run threshold and swim CSS tests, and adds the chosen one to the plan through the existing schedule endpoint. The screen names the other sessions of that day.
- Re-planning a week deleted scheduled tests. Reproduced on a local server and fixed: the delete skips workouts with intensity "test", and planner output may not use that mark.
- Checked in the simulator against a local server, also with large text in dark mode. Not checked on a physical iPhone.
- Results are still entered in the web app.
