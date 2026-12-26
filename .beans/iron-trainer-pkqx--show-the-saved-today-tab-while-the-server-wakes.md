---
# iron-trainer-pkqx
title: Show the saved Today tab while the server wakes
status: completed
type: task
priority: normal
created_at: 2026-12-26T19:59:49Z
updated_at: 2026-12-26T19:59:49Z
---

Part of epic iron-trainer-f36g. The first request after the server sleeps waits about 2.7 s, even for the page itself, so a returning athlete sees a blank page.

- [x] Measure first paint and Today data with a delayed first request, on Slow 4G and offline
- [x] Judge saved data and a saved page shell separately
- [x] Keep the last Today tab in the browser, tied to the signed-in athlete
- [x] Keep the page shell in a service worker with an update path and an off switch
- [x] Stop caching missing assets for a year
- [x] Test the guards, each shown failing without its check

## Summary of Changes

With the first request delayed by 2.7 s, the Today tab shows data after 0.4 s instead of 2.9 s, and also when the server is unreachable. Saved data alone gave 2.8 s and the page shell alone 3.1 s, so both are needed (ADR 0078).

`/api/status` now returns `athlete_id`, which the web app checks its copy against. Missing files under `/assets/` are no longer cached for a year.

Frontend tests now exist. They use Node's own test runner and run inside `npm run build`.
