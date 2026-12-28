---
# iron-trainer-rws3
title: Send a session header to alternative AI hosts
status: completed
type: feature
priority: normal
created_at: 2026-12-24T06:27:22Z
updated_at: 2026-12-25T02:06:00Z
---

OpenCode Go rejects requests without x-opencode-session (400 MissingSessionID). Add an optional setting that names the header; the value is random per request.

- [x] Setting, filter and tests, including that Strava never gets the header
- [x] ADR and docs
- [x] Real call to OpenCode with synthetic data

## Summary of Changes

The setting, docs and a real test are done. With synthetic data, Claude Haiku 5.5 handled the season plan, weekly workouts (with a 16000-token limit) and race fuelling. Qwen4 Max was too slow. The live app stays on Anthropic: the OpenCode Go docs say the plan is for coding agents.
