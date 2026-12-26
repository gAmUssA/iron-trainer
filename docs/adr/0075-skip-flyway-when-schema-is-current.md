# 0075: Skip Flyway at boot when the schema is current

- Status: Accepted
- Date: 2026-12-26

## Context

The Railway service sleeps when idle, so it boots many times a day, almost always on a schema
that is already up to date. Flyway needs about 40 sequential database round trips and a second
connection to find that out. Behind the Supabase pooler that is most of the boot.

Options considered:

- Run migrations in a separate deploy step and never at boot. Self-hosted installs migrate at
  boot, and nothing would then stop an instance from serving an old schema.
- Turn off Flyway's validation. That still costs most of the round trips, and it hides an
  edited migration.
- Open the port first and migrate in the background. Requests could then hit an old schema.
- Ask the database one question first, and run Flyway unless the answer is a clear yes.

## Decision

`SchemaMigration` reads the Flyway history table in one query and compares it with the
migrations in this build: version, description, type, checksum and success. Names and checksums
come from Flyway's own parser and checksum code.

It is a `FlywayConfigurationCustomizer`, which Quarkus calls at the point where it would run
Flyway itself: before Hibernate, the startup observers and the HTTP port. A startup observer was
tried first. Hibernate still connected at boot then, so it went before the migrations, and an
unreachable database took 31 seconds to fail the boot instead of 10.

It skips Flyway only when every row matches a bundled migration and every bundled migration is
either in the table or covered by the baseline row. Anything else runs a normal
`flyway.migrate()` with the same settings as before: a pending or changed migration, a failed
row, a newer database, a missing table, a repeatable or Java migration, a callback, a custom
schema, or a query that fails. The check never repairs, records or refuses anything itself. If the
database cannot be reached the boot fails, as before.

`quarkus.flyway.migrate-at-start` is left unset, because Quarkus offers no way to put a condition
on it. Setting it keeps its normal meaning and turns the quick check off:
`QUARKUS_FLYWAY_MIGRATE_AT_START=true` runs Flyway in full on every boot, `false` runs no
migrations at boot.

## Consequences

- A boot on a current schema makes one query for migrations. A boot that has work to do makes
  that query as well as everything Flyway did before.
- A Quarkus upgrade could stop calling the customizer at startup. Tests would then run on an
  empty database and fail; `SchemaMigrationOrderTest` checks the order directly.
- An operator can return to the old behaviour with one variable and no new build.
- The deploy log has a different "up to date" line; `docs/deploy.md` lists both.
- The parser and checksum classes are internal to Flyway. If an upgrade changes them, the build
  breaks or the check stops matching, and then Flyway runs. `SchemaMigrationTest` catches both.
- A repeatable migration or a callback turns the quick check off for every boot, and each boot
  logs one warning that says so. Extend the check when adding the first one.
