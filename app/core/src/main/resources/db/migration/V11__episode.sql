-- How an episode can be watched, the lowest level that unlocks it first: free, with a free account,
-- with a subscription, not at all. NULL = unknown
CREATE TYPE episode_availability AS ENUM ('free', 'account', 'paid', 'unavailable');

-- Episodes of TV series, a flat list. The season and the number are set only when the source states them
CREATE TABLE episode (
	id             bigint               GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
	uid            text                 NOT NULL UNIQUE,
	uri            text                 NOT NULL UNIQUE,
	program_id     bigint               NOT NULL,
	program_type   program_type         NOT NULL DEFAULT 'tv_series',
	title          text,
	description    text,
	image          text,
	season         integer,
	number         integer,
	date_published timestamptz,
	duration       interval,
	availability   episode_availability,
	-- Open-ended properties
	extra          jsonb                NOT NULL DEFAULT '{}',
	-- Indexing state
	active         boolean              NOT NULL DEFAULT true,
	modified_at    timestamptz          NOT NULL,
	CONSTRAINT episode_uid_format CHECK (uid ~ '^[0-9a-z]{16}$'),
	CONSTRAINT episode_program_is_series CHECK (program_type = 'tv_series'),
	CONSTRAINT episode_program_fk FOREIGN KEY (program_id, program_type)
		REFERENCES program (id, type) ON DELETE CASCADE,
	CONSTRAINT episode_season_range CHECK (season >= 0),
	CONSTRAINT episode_number_range CHECK (number >= 0)
);

-- Episodes of a program, in their order
CREATE INDEX episode_program_order ON episode (program_id, season, number, id);

-- Last pass that listed any episodes of the series, and the last one that listed all of them
ALTER TABLE program
	ADD COLUMN episodes_synced_at timestamptz,
	ADD COLUMN episodes_full_synced_at timestamptz;
