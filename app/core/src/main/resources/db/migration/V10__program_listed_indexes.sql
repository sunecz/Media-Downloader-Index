-- Listed programs: active, titled, on demand or of unknown availability. The API repeats this predicate,
-- with 'vod' as an inline literal, to match it. Other availabilities use the availability indexes of V8.
CREATE INDEX program_listed_order
	ON program (title, uri) INCLUDE (type)
	WHERE active AND title IS NOT NULL AND (availability IS NULL OR availability = 'vod');
CREATE INDEX program_listed_source_order
	ON program (source_id, title, uri) INCLUDE (type)
	WHERE active AND title IS NOT NULL AND (availability IS NULL OR availability = 'vod');

-- Vacuum after about 2% of the rows changed (default 20%), so the visibility map stays fresh for index-only scans
ALTER TABLE program SET (autovacuum_vacuum_scale_factor = 0.02, autovacuum_vacuum_insert_scale_factor = 0.02);
