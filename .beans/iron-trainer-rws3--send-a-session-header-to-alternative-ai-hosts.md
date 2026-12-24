---
# iron-trainer-rws3
title: Send a session header to alternative AI hosts
status: in-progress
type: feature
created_at: 2026-12-24T06:27:22Z
updated_at: 2026-12-24T06:27:22Z
---

OpenCode Go rejects requests without x-opencode-session (400 MissingSessionID). Add an optional setting that names the header; the value is random per request.

- [x] Setting, filter and tests, including that Strava never gets the header
- [x] ADR and docs
- [ ] Real call to OpenCode with synthetic data

The real call is waiting: the 1Password prompt timed out on 2026-12-24.
