---
# iron-trainer-vlos
title: Load web chart code on demand
status: in-progress
type: task
created_at: 2026-12-26T14:39:42Z
updated_at: 2026-12-26T14:39:42Z
---

Part of epic iron-trainer-f36g (performance and cost reduction).

The SPA ships one 870 kB JS file (252 kB gzip); recharts and its dependencies are over half of it and the Today view pulls them in. Split chart code into chunks fetched on the first chart-tab click.

- [x] Move ReadinessCard and PrCards into recharts-free modules
- [x] Replace the Today recovery sparkline with an inline SVG polyline
- [x] Lazy-load the chart tabs (Fitness, Recovery, WHOOP, Tests) and the admin failure sparkline behind Suspense
- [x] Handle a failed chunk load: reload once, otherwise show a message with a reload button
- [ ] Measure bundle sizes and browser timings before and after
- [ ] Prove the stale-chunk and offline paths in a real browser
