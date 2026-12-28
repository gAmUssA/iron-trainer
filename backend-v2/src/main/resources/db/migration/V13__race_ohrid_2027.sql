-- IRONMAN 70.3 Ohrid, North Macedonia: first edition, Sunday 2027-06-20.
-- The FastAPI seeder that filled this catalog was deleted with the decommission, so
-- migrations are now its only source. No cut-offs were published as of 2026-12-23;
-- these are the standard 70.3 limits (Races.cutoffsFor). Verify in the athlete guide.
INSERT INTO "public"."race"
    ("slug", "name", "date", "distance", "city", "country",
     "cutoff_swim_s", "cutoff_bike_s", "cutoff_finish_s")
VALUES
    ('im703-ohrid', 'IRONMAN 70.3 Ohrid', '2027-06-20', '70.3', 'Ohrid', 'North Macedonia',
     4200, 19800, 30600)
ON CONFLICT ("slug") DO NOTHING;
