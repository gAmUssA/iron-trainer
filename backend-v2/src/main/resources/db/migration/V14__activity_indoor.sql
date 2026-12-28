-- Indoor rides report a simulated speed, so the race projection must skip them.
-- New syncs set this from Strava. Rows already stored are recognised by device or
-- name; anything else stays NULL (unknown) and still counts as outdoor.
ALTER TABLE "activities" ADD COLUMN "indoor" integer;

UPDATE "activities" SET "indoor" = 1
WHERE lower(coalesce("device_name", '')) ~ '(zwift|trainerroad|rouvy|wahoo systm|mywhoosh|tacx)'
   OR lower(coalesce("name", '')) ~ '^(zwift|trainerroad|rouvy|mywhoosh)';
