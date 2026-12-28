---
# iron-trainer-sapo
title: Add IRONMAN 70.3 Ohrid 2027 and hide past races
status: completed
type: feature
priority: high
created_at: 2026-12-24T05:06:51Z
updated_at: 2026-12-24T05:08:16Z
---

The next planned race is IRONMAN 70.3 Ohrid, North Macedonia, on 2027-06-20. The catalog seeder went away with FastAPI, so migrations are now the only source of catalog races.

- [x] Add the race in migration V13
- [x] List only upcoming races by default, with include_past to opt out
- [x] Change the fallback race and the README and tour text
- [x] Full test suite passes

Cut-offs are the standard 70.3 limits. The organiser had published none as of 2026-12-23; verify them in the athlete guide.

## Summary of Changes

Migration V13 adds the race. GET /api/races now returns upcoming races unless include_past or month is given. The fallback race, README and tour text no longer name New York.
