-- How much a hint that found no change (a miss) counts against the hints of a class, from 0
-- (misses are ignored) to 1 (default, normal learning). Set by hand, NULL = inherit from the
-- class' kind's row, then 1. See README.md, Scheduling.
ALTER TABLE class_stats
	ADD COLUMN hint_miss_weight double precision,
	ADD CONSTRAINT class_stats_hint_miss_weight CHECK (hint_miss_weight BETWEEN 0 AND 1);
