---
# iron-trainer-gg2z
title: Send each AI request without chat history
status: completed
type: task
priority: normal
created_at: 2026-12-26T20:27:59Z
updated_at: 2026-12-26T20:46:48Z
---

The plan, nutrition and WHOOP AI requests are self-contained, so they should not carry chat history. Related epic: iron-trainer-f36g.

- [x] Turn chat history off for the three AI services
- [x] Test that each request holds one user message, in jobs and in one request
- [x] Full test suite
- [x] Native image check

## Summary of Changes

The plan, nutrition and WHOOP AI services no longer keep chat history. Each request holds the system prompt and one user message. Tests cover every service in background jobs and several calls in one request. The full suite (407 tests) passes, and the native image runs plan, check-in, nutrition and WHOOP jobs against a local stand-in for the AI host.
