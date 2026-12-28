---
# iron-trainer-1ult
title: Update frontend dependencies and clear npm audit findings
status: completed
type: task
priority: high
created_at: 2026-12-24T05:06:51Z
updated_at: 2026-12-24T05:08:33Z
---

React 19, React Router 7, Recharts 3, Vite 8 and TypeScript 7. npm audit on main reported 10 vulnerabilities (1 critical, 5 high, 4 moderate).

- [x] Update packages and lockfile
- [x] Fix the two TypeScript errors from the majors
- [x] Point the dev proxy at the Quarkus port
- [x] Browser check of all tabs in both themes at 1280 and 375 px, compared with the old build

## Summary of Changes

Updated every frontend package to its current major. npm audit now reports 0 vulnerabilities. The single bundle grew from 718 kB to 868 kB; splitting it is a possible follow-up.
