---
# iron-trainer-1fuf
title: Start web status and data loads in parallel on first paint
status: completed
type: task
created_at: 2026-12-26T14:01:39Z
updated_at: 2026-12-26T14:01:39Z
---

Part of epic iron-trainer-f36g (performance and cost reduction).

The web app waits for /api/status before starting the 9 dashboard data calls, so first load costs one extra round trip. Start both together; swallow data errors when status reports an unauthenticated visitor so the login gate renders as today.

- [x] Measure origin/main first load at 100 ms and 400 ms per request
- [x] Start status and loadData together in frontend/src/App.tsx
- [x] Measure the branch, authenticated and logged-out (AUTH_REQUIRED=true)
- [x] npm run build passes
- [x] PR open with before/after evidence, CI green, reviews handled

## Summary of Changes

The first-load effect in `frontend/src/App.tsx` now starts `api.status()` and `loadData()` together instead of waiting for status. A data error is shown only once status confirms the visitor may see data, so a signed-out visitor's 401s are swallowed and the login gate renders as before.

Measured in Chromium against production builds (median of 10, navigation start to last `/api` response): 321 ms to 211 ms at 100 ms added delay per request, 961 ms to 518 ms at 400 ms. Signed-out load: nine 401s, no error flash, login screen DOM identical to main. Shipped in PR #158; no reviews were posted by the time CI went green.

Follow-up: iron-trainer-pb06.
