-- How a program can be watched, the best way first: on demand, only as a broadcast in the EPG, not at all. NULL = unknown
CREATE TYPE program_availability AS ENUM ('vod', 'epg', 'unavailable');
ALTER TABLE program ADD COLUMN availability program_availability;

-- Listings filtered by availability, program_title_order serves the unfiltered ones
CREATE INDEX program_availability_listed ON program (availability, title, uri) WHERE active AND title IS NOT NULL;
