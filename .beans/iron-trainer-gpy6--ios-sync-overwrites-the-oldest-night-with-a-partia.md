---
# iron-trainer-gpy6
title: iOS sync overwrites the oldest night with a partial one
status: in-progress
type: bug
created_at: 2026-12-26T20:37:43Z
updated_at: 2026-12-26T20:37:43Z
---

Epic: iron-trainer-f36g.

recentSamples(days:) cut its read at exactly now minus N days. A sync during the clock hours of that night's sleep read only the rest of it, posted it, and the server upsert replaced the full values.

- [x] Reproduce with failing tests through NightAssembler
- [x] Read from an earlier boundary and drop days before the first complete day
- [ ] One full re-send after the update, to repair nights already damaged
- [ ] Full iOS unit tests pass; tests fail without the fix
