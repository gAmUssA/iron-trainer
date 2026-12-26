---
# iron-trainer-tc2o
title: Skip Flyway at boot when the schema is current
status: completed
type: task
priority: normal
created_at: 2026-12-26T14:01:55Z
updated_at: 2026-12-26T21:08:22Z
---

Epic: iron-trainer-f36g (10x Win Hunt). Decision: ADR 0075.

The Railway service sleeps when idle and boots many times a day on a schema that is already
current. Of 47 database round trips per boot (AUTH_REQUIRED=true, main at 0fabaa6), Flyway
makes 38.

- [x] Break down the boot round trips
- [x] Check the schema history with one query; run Flyway unless it is exactly current
- [x] Tests against real Postgres: current, baselined, pending, out of order, changed, renamed, failed, newer, empty, other schema, lost connection, unreachable, repeatable migration
- [x] ADR 0075, deploy notes
- [x] Measure JVM and native before and after, including bad conditions
- [x] Keep `QUARKUS_FLYWAY_MIGRATE_AT_START` working: true = full Flyway, false = no migrations
- [x] Log one warning per boot when a repeatable migration or callback turns the quick check off

## Findings

Round trips per boot before: first connection 5, Flyway 38 (it opens a second connection),
stale-job sweep 2, ingest-log retention 2. After: 10, with 1 for the schema check. The first
version of this branch went from 54 to 16; Hibernate's offline start and the JDBC application
name have since landed on main.

Not changed here:

- The stale-job sweep and the retention delete (4 trips) could run after the port opens. The
  sweep would then have to block new jobs until it finishes.
- A build older than the database refuses to boot (migration not resolved locally), before and
  after this change. Rolling back past a migration therefore fails.
- Quarkus tests bind port 8081, so two worktrees testing at once make each other fail with
  "Port already bound: 8081". `QUARKUS_HTTP_TEST_PORT` avoids it.

## Summary of Changes

`SchemaMigration` replaces Quarkus' `migrate-at-start`. It compares `flyway_schema_history` with
the bundled migrations in one query, at the same point of the boot, and runs `flyway.migrate()`
with unchanged settings whenever they are not identical or the check fails. Setting
`QUARKUS_FLYWAY_MIGRATE_AT_START` turns it off. Native binary at a 24 ms round trip, against
main at 0fabaa6: first page 1.44 s to 0.45 s after `docker run`.
