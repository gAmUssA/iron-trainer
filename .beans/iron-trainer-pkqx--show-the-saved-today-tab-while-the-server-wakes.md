---
# iron-trainer-pkqx
title: Show today's session while the server wakes
status: completed
type: task
priority: normal
created_at: 2026-12-26T19:59:49Z
updated_at: 2026-12-26T19:59:49Z
---

Part of epic iron-trainer-f36g. The first request after the server sleeps waits about 2.7 s, even for the page itself, so a returning athlete sees a blank page.

- [x] Measure first paint and Today data with a delayed first request, on Slow 4G and offline
- [x] Judge saved data and a saved page shell separately
- [x] Keep the race and coming sessions in the browser, tied to the signed-in athlete, without health data
- [x] Keep the page shell in a service worker with an update path and an off switch
- [x] Stop caching missing assets for a year
- [x] Recover from a missing chart chunk after a deploy with the worker in place
- [x] Test the guards, each shown failing without its check

## Summary of Changes

With the first request delayed by 2.7 s, today's planned session shows after 0.36 s instead of 2.8 s, and also when the server is unreachable. A version that also saved readiness and recovery figures was no faster, so no health data is saved (ADR 0078). That version is commit 6ce20d0 if it is wanted later.

`/api/status` now returns `athlete_id`, which the web app checks its copy against. Missing files under `/assets/` are no longer cached for a year.

Frontend tests now exist. They use Node's own test runner and run inside `npm run build`.
