# 0082: Activities are keyed by athlete and id

- Status: Proposed
- Date: 2026-12-26

## Context

`activities.id` is the Strava activity id and was the primary key on its own. Two athletes can
both have an activity with the same id, for example after a shared archive. Only one of them
could store it.

What depends on the key:

| Place | Use of the id | Change |
|---|---|---|
| `Activity` | `@Id` on `id` | `@IdClass` on `athlete_id` and `id`, as in `MetricDaily` |
| `StravaSync.upsert` (sync and archive import) | Looks stored rows up by id | Looks up by athlete and id |
| `StravaArchive` | Reads the id from the CSV | None |
| `DedupService.persistDeviceNames` | Updates rows by id | Takes the athlete |
| `Dedup`, `activities.primary_id` | Id of the kept recording, from one athlete's list | None |
| `GET /api/activities` | Second query for `raw_json` by id | Adds the athlete |
| `planned_workouts.matched_activity_id` | Id without a foreign key; the row has its own `athlete_id` | None |
| `Reconcile`, `Compliance`, fitness-test candidates | Read one athlete's activities | None |
| Prune, disconnect, metrics, dashboards | Filter by athlete | None |
| Admin user list | `count(a)` per athlete | `count(a.id)`, a single column of the key |
| Exports (FIT, ZWO, ITW, ZIP) | Built from planned workouts; read no activities | None |
| Foreign keys to `activities` | None exist | None |
| Indexes on athlete, sport, start date | Do not contain the id | None |
| Web app | Shows its own athlete's `id`, `matched_activity_id`, `activity_id` | None |
| iOS app | Reads no activity id | None |

Options considered:

- **Composite primary key `(athlete_id, id)`.** Every query already knows the athlete, and
  `metrics_daily` uses the same pattern. Only one index is rebuilt.
- **Surrogate key plus `UNIQUE (athlete_id, id)`.** This adds a column, a sequence and a second
  index, and rewrites every row. The API would have to keep the Strava id apart from the new key,
  and `primary_id` and `matched_activity_id` would either stay Strava ids or need a data
  migration. A generated key also stops Hibernate from batching inserts if it is an identity
  column. Nothing needs a single-column reference to an activity today.

## Decision

- The primary key of `activities` is `(athlete_id, id)`. Migration V15 replaces the constraint in
  one `ALTER TABLE` and keeps its name.
- `id`, `primary_id` and `matched_activity_id` stay Strava ids, in the database and in the API.
  They mean something only together with the `athlete_id` of the same row.
- V15 waits at most 10 seconds for its lock. After that the boot fails and nothing has changed.

## Consequences

- Every query that selects activities by id must also filter by athlete.
- The API responses and the statement counts stay the same.
- `ix_activities_athlete_id` is now covered by the primary key. It stays, to keep this change small.

### Locks and time

V15 holds `ACCESS EXCLUSIVE` on `activities` and its key index until it commits, so reads and
writes of that table wait. Other application tables are not locked. No row is rewritten.
Measured on a local Postgres 17 with 3 kB of `raw_json` per row, warm cache, five runs:

| Rows | Table size | `ALTER TABLE` |
|---|---|---|
| 2,700 | 9 MB | 1.3 to 1.5 ms |
| 12,000 | 38 MB | 3.2 to 3.5 ms |
| 100,000 | 315 MB | 16 to 20 ms |

A hosted database is slower, mostly by its network round trips.

### Going back

An instance of the previous version that is already running keeps working on the new schema until
two athletes store the same id. After that its writes to such a row fail and roll back, and its
activities feed can return the wrong `raw_json` for that id, because it reads `raw_json` by id
alone. Let the old instance stop soon after the new one is healthy. The previous version does not
start on the new schema: Flyway reports `Detected applied migration not resolved locally: 15`. To
go back, stop the app and run this before starting the old version:

```sql
BEGIN;
SET LOCAL lock_timeout = '10s';
ALTER TABLE activities
    DROP CONSTRAINT activities_pkey,
    ADD CONSTRAINT activities_pkey PRIMARY KEY (id);
DELETE FROM flyway_schema_history WHERE version = '15';
COMMIT;
```

This loses no data while no id is stored twice. If one is, the statement fails and changes
nothing. List those ids, decide which athlete's row to delete, and run it again:

```sql
SELECT id, array_agg(athlete_id) FROM activities GROUP BY id HAVING count(*) > 1;
```

The deleted rows come back only from a backup, or from a new sync or import.
