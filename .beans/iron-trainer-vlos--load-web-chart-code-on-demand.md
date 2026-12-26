---
# iron-trainer-vlos
title: Load web chart code on demand
status: completed
type: task
priority: normal
created_at: 2026-12-26T14:39:42Z
updated_at: 2026-12-26T19:04:34Z
---

Part of epic iron-trainer-f36g (performance and cost reduction).

The SPA ships one 870 kB JS file (252 kB gzip); recharts and its dependencies are over half of it and the Today view pulls them in. Split chart code into chunks fetched on the first chart-tab click.

- [x] Move ReadinessCard and PrCards into recharts-free modules
- [x] Replace the Today recovery sparkline with an inline SVG polyline
- [x] Lazy-load the chart tabs (Fitness, Recovery, WHOOP, Tests) and the admin failure sparkline behind Suspense
- [x] Handle a failed chunk load: reload once, otherwise show a message with a reload button
- [x] Measure bundle sizes and browser timings before and after
- [x] Prove the stale-chunk and offline paths in a real browser

## Summary of Changes

- ReadinessCard and PrCards live in their own modules, and the Today sparkline is a plain SVG, so the entry chunk no longer contains recharts.
- Fitness, Recovery and WHOOP load through `lazyChunk` inside a `LazyBoundary`, as do the small charts in Tests and the admin console.
- A failed chunk load reloads the page once when the server answers and the visitor is still on that view. Otherwise the view shows a message with a reload button.
- First-load JavaScript went from 870.5 kB (252 kB gzip) to 379.7 kB (117.5 kB gzip). The first chart tab downloads the rest.
- ADR 0076 records the rule for later chart views.
