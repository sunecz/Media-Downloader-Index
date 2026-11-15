-- Generic change signals of listed entries: an opaque version per listed item (e.g. a sitemap's
-- lastmod as epoch microseconds, a content hash, a counter) replaces the sitemap-specific lastmod.
-- The existing lastmods are converted to the version sitemaps produce, so no false hints follow.
ALTER TABLE tracked_entry ADD COLUMN last_version text;

UPDATE tracked_entry
SET last_version = (extract(epoch FROM last_lastmod) * 1000000)::bigint::text
WHERE last_lastmod IS NOT NULL;

ALTER TABLE tracked_entry DROP COLUMN last_lastmod;
