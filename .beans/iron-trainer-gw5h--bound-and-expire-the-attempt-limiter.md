---
# iron-trainer-gw5h
title: Bound and expire the attempt limiter
status: completed
type: bug
priority: normal
created_at: 2026-12-27T01:29:04Z
updated_at: 2026-12-27T01:34:47Z
---

Pairing and admin login limits should count attempts per connecting client and forget them after the window. Decision: docs/adr/0080-attempt-limits-per-connecting-client.md

- [x] Identify the client by the address the deployment's proxy reports, or the socket address
- [x] Drop expired entries and cap the number of clients held
- [x] Tests with a controlled clock and over HTTP
- [x] ADR 0080, deploy and self-host docs
- [x] Full backend suite passes

## Summary of Changes

- `ClientAddress` identifies the connecting client: `X-Real-IP` on Railway, the header named in `CLIENT_IP_HEADER` elsewhere, otherwise the socket address. IPv6 counts per /64.
- `ClaimThrottle` drops expired entries on every call and holds at most 5,000 clients below the limit and 5,000 at the limit. The limit is still 10 failures per 60 s; messages and status codes are unchanged.
- ADR 0080 records the rule. Full backend suite: 487 tests, 0 failures.
