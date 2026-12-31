-- First-half and second-half averages of one long session, measured from its archive file.
-- Additive: stored activities get no row until their file is imported again (ADR 0089).
SET LOCAL lock_timeout = '10s';

CREATE TABLE "activity_hr_drift" (
    "athlete_id" integer NOT NULL,
    "activity_id" bigint NOT NULL,
    "schema_version" integer NOT NULL,
    "sport" character varying NOT NULL,
    "moving_s" integer NOT NULL,
    -- Why the halves cannot be compared; null when they can.
    "reason" character varying,
    "hr_first" double precision,
    "hr_second" double precision,
    -- Metres per second for a run, watts for a ride.
    "output_first" double precision,
    "output_second" double precision,
    PRIMARY KEY ("athlete_id", "activity_id"),
    FOREIGN KEY ("athlete_id", "activity_id") REFERENCES "activities" ("athlete_id", "id") ON DELETE CASCADE,
    CONSTRAINT "activity_hr_drift_values_or_reason" CHECK (
        ("reason" IS NULL AND num_nonnulls("hr_first", "hr_second", "output_first", "output_second") = 4
            AND "hr_first" > 0 AND "hr_second" > 0 AND "output_first" > 0 AND "output_second" > 0)
        OR ("reason" IS NOT NULL AND num_nonnulls("hr_first", "hr_second", "output_first", "output_second") = 0))
);
