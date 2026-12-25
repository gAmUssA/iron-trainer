---
# iron-trainer-9ibr
title: AI calls fail in background jobs
status: completed
type: bug
priority: high
created_at: 2026-12-25T02:41:44Z
updated_at: 2026-12-25T02:41:44Z
---

Plan generation, the weekly check-in and race nutrition run as background jobs. The AI clients were request-scoped, so jobs threw ContextNotActiveException before sending anything, and the app showed its template. Seen in production on 2026-12-24.

- [x] Reproduce with a test that runs both AI clients in a job
- [x] Fix the scope

## Summary of Changes

The AI clients are application-scoped, so they work in background jobs. A test runs both clients in a real job; it failed with the production error before the fix.
