---
# iron-trainer-wv5e
title: Keep database connections open between visits
status: in-progress
type: task
created_at: 2026-12-27T03:29:13Z
updated_at: 2026-12-27T03:29:13Z
---

Part of epic iron-trainer-f36g (10x win hunt). The server no longer sleeps, but the connection pool empties after 5 idle minutes, so most visits pay for new TLS connections.

- [x] Choose pool settings from the Agroal source and measurements
- [x] Set them in application.properties
- [x] Tests: minimum kept, dead idle connection replaced, silent connection does not hang a request
- [x] Measure before and after, true idle time and bad conditions
- [x] Document the connection budget in docs/deploy.md

- [ ] Owner decides that Railway sleep stays off for good (this change defeats it)
- [ ] Check that the Supabase Pool Size is at least 15

Measurements and trade-offs are in ADR 0085.
