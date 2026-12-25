---
# iron-trainer-027k
title: Fix AI reply limit and sport names
status: completed
type: bug
created_at: 2026-12-25T02:06:00Z
updated_at: 2026-12-25T02:06:00Z
---

Found while testing Claude Haiku 5.5 through OpenCode with synthetic data on 2026-12-24.

- The 4000-token reply limit cut off weekly workouts (Haiku needed 5626 to 7991 tokens, over half of it thinking), so the app silently used the template.
- The model wrote sports as 'run', which skips the per-sport safety cap (4 h instead of 2.5 h for a run) and activity matching.

- [x] Raise the reply limit
- [x] Normalise sport names, reject unknown ones
- [x] Tests

## Summary of Changes

Replies may use 16000 tokens and take 120 seconds. Sport names are checked before the session caps run, and unknown sports fall back to the template. See ADR 0072.
