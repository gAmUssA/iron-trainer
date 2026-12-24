# 0069: Configurable Anthropic-compatible endpoint and model

- Status: Accepted
- Date: 2026-12-24

## Context

The AI features (plan, week adaptation, race-day nutrition) always called `api.anthropic.com`
with a fixed model. Trying another host needed a code change.

## Decision

- `ANTHROPIC_BASE_URL` sets the host root, without `/v1`. This is how the official Anthropic
  SDKs define it, so one value works across tools. The app adds `/v1/`, which the LangChain4j
  extension needs.
- `ANTHROPIC_MODEL` sets the model id, because other hosts often name models differently.
- The defaults are unchanged: `https://api.anthropic.com` and `claude-sonnet-4-6`.
- Only hosts that speak the Anthropic Messages API are supported. An OpenAI-style API would
  need another LangChain4j extension.

## Consequences

- The API key and the athlete's thresholds, zones and fitness summary go to the configured
  host. The operator must trust it, and the public privacy page names Anthropic only, so a
  hosted deployment that switches must update that page first.
- A wrong host does not break the app. Calls fall back to the deterministic template and log
  the reason.
