---
# iron-trainer-wv5e
title: Keep database connections open between visits
status: scrapped
type: task
priority: normal
created_at: 2026-12-27T03:29:13Z
updated_at: 2026-12-29T04:27:20Z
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

## Reasons for Scrapping

The gain is about 0.1 s per request after an idle period, measured locally. An independent review found that the pool sets no maximum size, so a deploy could use more connections than the database pooler allows. The open connections would also stop Railway from putting the server to sleep, which stays an open option until the next bill. The branch is kept.
