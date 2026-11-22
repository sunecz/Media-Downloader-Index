-- Program lists ordered by title, uri (keyset pagination), replace the indexes of V2 and V6
DROP INDEX program_title_order;
DROP INDEX program_source_title_order;
DROP INDEX program_availability_listed;

-- Active programs, one index per filtered set of source and availability, type filtered on the index tuple.
-- Queries must use `active`, not `active IS TRUE`, to match the predicate.
CREATE INDEX program_active_order
	ON program (title, uri) INCLUDE (type) WHERE active AND title IS NOT NULL;
CREATE INDEX program_active_source_order
	ON program (source_id, title, uri) INCLUDE (type) WHERE active AND title IS NOT NULL;
CREATE INDEX program_active_availability_order
	ON program (availability, title, uri) INCLUDE (type) WHERE active AND title IS NOT NULL;
CREATE INDEX program_active_source_availability_order
	ON program (source_id, availability, title, uri) INCLUDE (type) WHERE active AND title IS NOT NULL;

-- Inactive programs, a small set, all filters on the index tuple
CREATE INDEX program_inactive_order
	ON program (title, uri) INCLUDE (source_id, availability, type) WHERE NOT active AND title IS NOT NULL;

-- Dataset version bumps
CREATE INDEX program_modified_at ON program (modified_at);
