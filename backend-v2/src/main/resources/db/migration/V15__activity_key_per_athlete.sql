-- Two athletes can both have an activity with the same Strava id, so the id is
-- unique per athlete. Only the key index changes: no row is rewritten.
-- See docs/adr/0082 for the locks, the timings and the SQL to go back.
SET LOCAL lock_timeout = '10s';

ALTER TABLE "activities"
    DROP CONSTRAINT "activities_pkey",
    ADD CONSTRAINT "activities_pkey" PRIMARY KEY ("athlete_id", "id");
