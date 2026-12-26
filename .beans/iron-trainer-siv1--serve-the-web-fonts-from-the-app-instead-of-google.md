---
# iron-trainer-siv1
title: Serve the web fonts from the app instead of Google Fonts
status: completed
type: task
priority: normal
created_at: 2026-12-26T18:50:36Z
updated_at: 2026-12-26T19:19:21Z
---

Part of epic iron-trainer-f36g. The Google Fonts stylesheet blocks the first paint; a hung font host keeps the page blank for about 30 s.

- [x] Serve both families from the app with the same character ranges
- [x] Remove Google from the Content-Security-Policy, the privacy page and ADR 0074
- [x] Test the policy and the font cache header, each shown failing without the change
- [x] Measure first paint before and after, and compare screenshots

## Summary of Changes

Both families now come from the Fontsource packages and are served under `/assets/` with a one-year cache. The policy and the privacy page no longer mention Google, and ADR 0077 replaces that part of 0074.

With a hung font host the first paint went from 30,084 ms to 48 ms (median of 3). On a normal network it is about the same. Screenshots of all eight tabs at 1280 and 390 px are identical pixel for pixel.

`StaticCacheHeadersTest` is new; it and `SecurityHeadersTest` fail without the matching change.
