-- The API counts listed episodes by active and availability, included to keep the count index-only.
-- The new index is built first, as a drop locks the table until the migration commits.
CREATE INDEX episode_program_order_new
	ON episode (program_id, season, number, id) INCLUDE (active, availability);

DROP INDEX episode_program_order;
ALTER INDEX episode_program_order_new RENAME TO episode_program_order;

-- Vacuum as program does, and leave room on new pages for HOT updates of synced_at
ALTER TABLE episode SET (
	autovacuum_vacuum_scale_factor = 0.02,
	autovacuum_vacuum_insert_scale_factor = 0.02,
	fillfactor = 90
);
