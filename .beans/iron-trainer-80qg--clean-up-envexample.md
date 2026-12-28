---
# iron-trainer-80qg
title: Clean up .env.example
status: completed
type: task
priority: low
created_at: 2026-12-24T05:21:51Z
updated_at: 2026-12-24T05:21:51Z
---

Split out of iron-trainer-q4xs.

- [x] Remove the FastAPI-era variables that nothing reads (the unmerged branch docs/race-plan-70.3-ny already has a rewrite to start from)
- [x] Add ANTHROPIC_BASE_URL and ANTHROPIC_MODEL as commented, optional entries

## Summary of Changes

Replaced the file with the rewrite from docs/race-plan-70.3-ny, set the race to the current default (Ohrid 2027), and added the optional AI host and model.
