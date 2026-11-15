-- Ordering of human-readable titles and names: Czech rules (Č after C, CH after H, ...) and numbers
-- by value (2 before 10). After an ICU upgrade, reindex and ALTER COLLATION name_order REFRESH VERSION.
CREATE COLLATION name_order (provider = icu, locale = 'cs-u-kn');

DROP INDEX program_title_order;
DROP INDEX program_source_title_order;

ALTER TABLE program ALTER COLUMN title TYPE text COLLATE name_order;
ALTER TABLE source  ALTER COLUMN title TYPE text COLLATE name_order;
ALTER TABLE genre   ALTER COLUMN title TYPE text COLLATE name_order;
ALTER TABLE country ALTER COLUMN title TYPE text COLLATE name_order;
ALTER TABLE person  ALTER COLUMN name  TYPE text COLLATE name_order;

-- Keyset pagination of program lists ordered by title
CREATE INDEX program_title_order ON program (title, uri);
CREATE INDEX program_source_title_order ON program (source_id, title, uri);
