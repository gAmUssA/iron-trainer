---
# iron-trainer-80qg
title: Clean up .env.example
status: todo
type: task
priority: low
created_at: 2026-12-24T05:21:51Z
updated_at: 2026-12-24T05:21:51Z
---

Split out of iron-trainer-q4xs.

- [ ] Remove the FastAPI-era variables that nothing reads (the unmerged branch docs/race-plan-70.3-ny already has a rewrite to start from)
- [ ] Add ANTHROPIC_BASE_URL and ANTHROPIC_MODEL as commented, optional entries
