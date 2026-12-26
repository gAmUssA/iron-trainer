---
# iron-trainer-pb06
title: Chart range change re-runs the full first-load effect
status: completed
type: bug
priority: normal
created_at: 2026-12-26T14:12:10Z
updated_at: 2026-12-26T19:47:33Z
---

Found while working on iron-trainer-1fuf; read from the code, not reproduced in a browser.

In frontend/src/App.tsx the first-load effect depends on loadData, and loadData depends on pmcRange and trendsRange. changePmcRange / changeTrendsRange set that state, so each range click gives loadData a new identity and re-runs the effect: /api/status plus all 9 data calls, on top of the single range request. The comment above changePmcRange says range changes must not cause a full dashboard reload.

- [x] Reproduce in a browser and count requests per range click (11, expected 1)
- [x] Make the first-load effect run once without changing safeLoad/reload behaviour
- [x] Order click and full-load responses per chart, so old data never shows under a new range
- [x] Keep a failed click's error when a full load that skipped that chart succeeds
- [x] Compare production builds before and after in headless Chromium
- [x] `npm run build` passes

## Summary of Changes

`loadData` in frontend/src/App.tsx no longer depends on the selected ranges, so a range click sends 1 request instead of 11. `useSeriesRequests` holds each chart's selected range, last started request and last shown request in a ref. Clicks and full loads both take ids from it. A response, or a click's failure, counts only if its range is still selected and nothing newer is on screen.

Each chart's click error is kept apart from the full-load error. Otherwise a sync reload that finished after a failed click cleared the banner and left the old range's data under the new button.

A failed click now leaves the old chart under the new button, with the error banner, until a retry or another click succeeds. The accidental full reload used to hide that.

The frontend has no test runner, so the browser comparison is recorded in the PR and not in the repo.
