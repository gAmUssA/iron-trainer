---
# iron-trainer-pb06
title: Chart range change re-runs the full first-load effect
status: todo
type: bug
created_at: 2026-12-26T14:12:10Z
updated_at: 2026-12-26T14:12:10Z
---

Found while working on iron-trainer-1fuf; read from the code, not reproduced in a browser.

In frontend/src/App.tsx the first-load effect depends on loadData, and loadData depends on pmcRange and trendsRange. changePmcRange / changeTrendsRange set that state, so each range click gives loadData a new identity and re-runs the effect: /api/status plus all 9 data calls, on top of the single range request. The comment above changePmcRange says range changes must not cause a full dashboard reload.

- [ ] Reproduce in a browser and count requests per range click
- [ ] Make the first-load effect run once without changing safeLoad/reload behaviour
