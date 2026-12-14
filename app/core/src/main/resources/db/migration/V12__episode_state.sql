-- The sync state of the episodes moves from the program to its tracked entry
ALTER TABLE program
	DROP COLUMN episodes_synced_at,
	DROP COLUMN episodes_full_synced_at;

-- The handler's own resumable state, NULL = none
ALTER TABLE tracked_entry ADD COLUMN state jsonb;

-- The last time a listing saw the episode
ALTER TABLE episode ADD COLUMN synced_at timestamptz;
UPDATE episode SET synced_at = modified_at;
ALTER TABLE episode ALTER COLUMN synced_at SET NOT NULL;
