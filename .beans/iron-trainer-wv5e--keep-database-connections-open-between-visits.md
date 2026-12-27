---
# iron-trainer-wv5e
title: Keep database connections open between visits
status: in-progress
type: task
created_at: 2026-12-27T03:29:13Z
updated_at: 2026-12-27T03:29:13Z
---

Part of epic iron-trainer-f36g (10x win hunt). The server no longer sleeps, but the connection pool empties after 5 idle minutes, so most visits pay for new TLS connections.

- [ ] Choose pool settings from the Agroal source and measurements
- [ ] Set them in application.properties
- [ ] Tests: minimum kept, dead idle connection replaced, silent connection does not hang a request
- [ ] Measure before and after, true idle time and bad conditions
- [ ] Document the connection budget in docs/deploy.md
