-- What the listing gave the entry, see README.md, Listing payload
ALTER TABLE tracked_entry ADD COLUMN payload jsonb;
