---
# iron-trainer-tc2o
title: Skip Flyway at boot when the schema is current
status: completed
type: task
priority: normal
created_at: 2026-12-26T14:01:55Z
updated_at: 2026-12-26T15:03:53Z
---

Epic: iron-trainer-f36g (10x Win Hunt). Decision: ADR 0075.

The Railway service sleeps when idle and boots many times a day on a schema that is already
current. Of 54 database round trips per boot (AUTH_REQUIRED=true), Flyway makes 39.

- [x] Break down the boot round trips
- [x] Check the schema history with one query; run Flyway unless it is exactly current
- [x] Tests against real Postgres: current, baselined, pending, out of order, changed, renamed, failed, newer, empty, other schema, lost connection, unreachable, repeatable migration
- [x] ADR 0075, deploy notes
- [x] Measure JVM and native before and after, including bad conditions

## Findings

Round trips per boot before: first connection 6, Flyway 39 (34 statements and a second
connection of 5), Hibernate metadata 5, stale-job sweep 2, ingest-log retention 2. After: 16.

Not changed here:

- `quarkus.hibernate-orm.database.start-offline=true` removes the 5 Hibernate trips. Native, 24 ms
  round trip: started in 0.37 s instead of 0.49 s. Hibernate then guesses driver features, so the
  SQL it sends for inserts has to be compared first.
- The stale-job sweep and the retention delete (4 trips) could run after the port opens. The
  sweep would then have to block new jobs until it finishes.
- A build older than the database refuses to boot (migration not resolved locally), before and
  after this change. Rolling back past a migration therefore fails.

## Summary of Changes

`SchemaMigration` replaces Quarkus' `migrate-at-start`. It compares `flyway_schema_history` with
the bundled migrations in one query, at the same point of the boot, and runs `flyway.migrate()`
with unchanged settings whenever they are not identical or the check fails. Native binary at a
24 ms round trip: first page 1.63 s to 0.60 s after process start.
