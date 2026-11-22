-- A change the source announced, e.g. a program becoming playable
ALTER TABLE tracked_entry ADD COLUMN expected_change_at timestamptz;

-- The last fetch the learning counted
ALTER TABLE tracked_entry ADD COLUMN last_observed_at timestamptz;
UPDATE tracked_entry SET last_observed_at = last_fetched_at;
