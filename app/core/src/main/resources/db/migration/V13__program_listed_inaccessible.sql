-- The API also filters listed programs by inaccessible_since, included to keep its counts index-only.
-- The new indexes are built first, as a drop locks the table until the migration commits.
CREATE INDEX program_listed_order_new
	ON program (title, uri) INCLUDE (type, inaccessible_since)
	WHERE active AND title IS NOT NULL AND (availability IS NULL OR availability = 'vod');
CREATE INDEX program_listed_source_order_new
	ON program (source_id, title, uri) INCLUDE (type, inaccessible_since)
	WHERE active AND title IS NOT NULL AND (availability IS NULL OR availability = 'vod');

DROP INDEX program_listed_order, program_listed_source_order;
ALTER INDEX program_listed_order_new RENAME TO program_listed_order;
ALTER INDEX program_listed_source_order_new RENAME TO program_listed_source_order;
