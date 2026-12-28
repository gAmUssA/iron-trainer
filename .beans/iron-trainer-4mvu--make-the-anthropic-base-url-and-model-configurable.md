---
# iron-trainer-4mvu
title: Make the Anthropic base URL and model configurable
status: completed
type: feature
priority: normal
created_at: 2026-12-24T05:19:48Z
updated_at: 2026-12-24T05:23:21Z
---

Let the operator point the AI features at an alternative Anthropic-compatible host without a code change.

- [x] ANTHROPIC_BASE_URL (host root, same convention as the official SDKs) and ANTHROPIC_MODEL
- [x] Test proves requests, key and model reach the configured host
- [x] Log week-adapt LLM failures, which were swallowed silently
- [x] Docs: self-host, deploy, compose comment; ADR 0069

## Summary of Changes

`ANTHROPIC_BASE_URL` (host root, no `/v1`) and `ANTHROPIC_MODEL` now configure the AI features. Defaults are unchanged. A WireMock test proves that the path, key and model reach the configured host and that a host error becomes the usual fallback. Week adaptation now logs why the AI was unavailable. ADR 0069 and the self-host and deploy docs explain it.
