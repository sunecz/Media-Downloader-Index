-- The longest a hinted entry of a class waits after the change. Set by hand, NULL = inherit from
-- the class' kind's row, then no limit. See README.md, Scheduling.
ALTER TABLE class_stats
	ADD COLUMN hint_max_delay interval,
	ADD CONSTRAINT class_stats_hint_max_delay CHECK (hint_max_delay >= interval '0');
