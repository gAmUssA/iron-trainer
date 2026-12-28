---
# iron-trainer-tqg6
title: Draw long-range fitness charts quickly
status: completed
type: task
priority: normal
created_at: 2026-12-26T22:10:31Z
updated_at: 2026-12-26T23:15:08Z
---

Part of epic iron-trainer-f36g. With 10 years of data, choosing All on the Fitness tab blocks the page for seconds: one SVG circle per session, and every chart redraws for any change.

- [x] Measure the current baseline on athletes 2 and 3
- [x] Redraw a chart only when its own data or unit changes
- [x] Draw all session dots in a few paths, with none dropped
- [x] Test the helpers, each shown failing with its behaviour broken
- [x] Compare screenshots, tooltips and keyboard steps with main

## Summary of Changes

With 12,000 activities and a 4x slower CPU, choosing All on the fitness chart now blocks the page for 0.24 s instead of 3.8 s, and on the sport charts for 0.29 s instead of 1.4 s. The unit switch takes 0.11 s instead of 1.3 s, and the theme switch no longer blocks.

- Each chart redraws only when its own data or unit changes.
- Session dots are drawn in at most 24 paths per chart. Every session is still there, and overlapping dots still look darker.
- Lines longer than 400 points appear at once instead of drawing in over 1.5 s. No points were removed.
- `npm run build` now runs the frontend tests with Node's own test runner.

At the default 6 months the first opening of the tab gains almost nothing.
