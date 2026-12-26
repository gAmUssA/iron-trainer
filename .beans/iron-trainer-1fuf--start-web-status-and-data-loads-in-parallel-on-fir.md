---
# iron-trainer-1fuf
title: Start web status and data loads in parallel on first paint
status: in-progress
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
- [ ] PR open with before/after evidence, CI green, reviews handled
