# 0071: Optional session header for the AI host

- Status: Accepted
- Date: 2026-12-24
- Extends: 0069

## Context

Some hosts that speak the Anthropic Messages API reject requests without a session header.
OpenCode Go returns 400 `MissingSessionID` unless `x-opencode-session` is set. The LangChain4j
extension has no setting for extra headers.

## Decision

- `ANTHROPIC_SESSION_HEADER` names the header. It is unset by default, so nothing changes for
  Anthropic.
- The value is a new random UUID for each request. It is never derived from the athlete, so
  the host cannot use it to link requests to a person.
- A REST client filter adds it, only when the request goes to the configured AI host. Strava
  and WHOOP never receive it.

## Consequences

- A host that uses the session for caching gets no benefit from it. The app sends independent
  requests, so there is little to cache.
- Only one header is supported. A host that needs more would need a new decision.
