-- Older clients did not distinguish activity prefill from manual entry.
ALTER TABLE fitness_test_result ADD COLUMN manual_entry boolean NOT NULL DEFAULT false;
ALTER TABLE athlete ADD COLUMN manual_weekly_hours double precision;
