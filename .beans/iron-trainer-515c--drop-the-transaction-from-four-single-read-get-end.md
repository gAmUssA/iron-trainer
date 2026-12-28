---
# iron-trainer-515c
title: Drop the transaction from four single-read GET endpoints
status: completed
type: task
priority: normal
created_at: 2026-12-26T14:05:06Z
updated_at: 2026-12-26T14:10:32Z
---

Part of epic iron-trainer-f36g (performance and cost reduction).

GET /api/athlete, /api/health/recovery, /api/status and /api/me each run one SELECT inside @Transactional, so every call pays an extra COMMIT round trip to the database (about 20-30 ms over the production pooler) and gains nothing: there is no write and no second read to keep consistent.

- [x] Confirm each method does one read, no write, no lazy access after the query
- [x] Add tests that pin the database work and the exact JSON per endpoint, run them on the old code
- [x] Remove the annotation from the four methods
- [x] Full backend test suite green

## Findings

Each method was read before the change:

- `ProfileResource.getProfile`: one `Athlete.findById`; `profileResponse` copies plain columns.
- `HealthResource.recovery`: one paged `DailyRecovery` query; the loop copies plain columns.
- `StatusResource.status`: at most one `Athlete.findById`; `Races.effectiveRace` reads plain columns and configuration.
- `StatusResource.me`: at most one `Athlete.findById`.

`Athlete` and `DailyRecovery` have no associations, so nothing loads lazily after the query. None of the four writes.

Measured with Hibernate statistics around one authenticated request (bearer token), same for all four endpoints:

| | statements | transactions | round trips |
|---|---|---|---|
| before | 2 | 1 | 3 |
| after | 2 | 0 | 2 |

One of the two statements is the token lookup in the auth filter, which never ran in the transaction. With a session cookie the request goes from 2 round trips to 1.

## Summary of Changes

- Removed `@Transactional` from the four read-only GET methods and the two imports it left unused.
- Added `DbWork`, a test helper that counts statements and transactions for one action.
- `StatusEndpointsTest` and `HealthEndpointTest` now pin, per endpoint, the exact JSON for a seeded athlete and the database work (2 statements, 0 transactions). The JSON assertions pass on the old code too; only the transaction count differed.
- Full backend suite: 347 tests, 0 failures.
