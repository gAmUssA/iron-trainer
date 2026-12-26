---
# iron-trainer-agz0
title: Show today's saved readiness at once and refresh it after a health sync
status: completed
type: task
priority: normal
created_at: 2026-12-26T18:47:44Z
updated_at: 2026-12-26T19:36:51Z
---

Epic: iron-trainer-f36g (10x Win Hunt).

The Today banner waits for GET /api/metrics/readiness/today (production foreground p95 2.7-3.3 s) although the widget snapshot already holds today's call. Nothing re-reads readiness after a health sync stores last night's data, so the call can be wrong until the next refresh.

- [x] Show the saved call at once, only when it is for today
- [x] Keep it when a request fails or hangs, drop it on sign-out and re-pair
- [x] Fetch readiness again after a sync that stored data, update banner and snapshot
- [x] Hide yesterday's call when the day changes while the app is open
- [x] Unit tests, each shown failing with the fix reverted
- [x] Simulator timing before and after, plus bad conditions

## Evidence

iPhone 17 simulator, iOS 27.0, local server that delays every answer 2.7 s, times from process start, 6 runs each:

- Banner before: 3170-3229 ms (median 3206). After: 484-978 ms (median 497), 7-12 ms after the Today view appears.
- Sync that stores data and changes the call, 5 runs each: before, the banner still said GO HARD at the end in 5 of 5; after, it changed to GO EASY in 5 of 5.
- Server down, and server that never answers: the saved call stays. Before, no banner.
- Local midnight while open: yesterday's call leaves the screen. The harness posted NSCalendarDayChanged; delivery by iOS was not tested.

## Summary of Changes

ImportModel now owns readiness and starts from the widget snapshot. The banner shows it only when its day is today. Requests are numbered, so an answer from before a sync or from a forgotten account is dropped. NativeHealthSync refreshes readiness after a sync that stored data, which costs three more GETs per such sync.
