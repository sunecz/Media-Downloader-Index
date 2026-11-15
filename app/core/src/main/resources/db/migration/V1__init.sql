-- Countries are seeded by R__countries.sql.
-- After changing the schema, regenerate the jOOQ classes (see README.md).

CREATE TYPE program_type AS ENUM ('movie', 'tv_series');

-- Values are named as the respective schema.org properties
CREATE TYPE credit_role AS ENUM ('actor', 'director');

-- Version of the dataset, incremented whenever the dataset changes
CREATE TABLE dataset_meta (
	id        smallint    NOT NULL PRIMARY KEY,
	version   integer     NOT NULL,
	-- The newest program modification the current version covers
	bumped_at timestamptz,
	CONSTRAINT dataset_meta_single_row CHECK (id = 1)
);

INSERT INTO dataset_meta (id, version) VALUES (1, 0);

-- Websites (plugins) programs are extracted from
CREATE TABLE source (
	id    smallint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
	name  text     NOT NULL UNIQUE,
	title text
);

-- Single-table inheritance of Program -> Movie, TV Series
CREATE TABLE program (
	id                 bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
	uid                text         NOT NULL UNIQUE,
	uri                text         NOT NULL UNIQUE,
	type               program_type NOT NULL,
	source_id          smallint     NOT NULL REFERENCES source (id),
	title              text,
	description        text,
	image              text,
	-- Production year
	year               smallint,
	-- Minimum recommended audience age
	age_rating         smallint,
	-- Movie
	date_published     timestamptz,
	duration           interval,
	-- TV Series
	start_date         date,
	end_date           date,
	number_of_seasons  integer,
	number_of_episodes integer,
	-- Open-ended properties
	extra              jsonb        NOT NULL DEFAULT '{}',
	-- Cleaned-up source data, kept to be able to re-derive the columns without re-crawling
	source_data        jsonb        COMPRESSION lz4 NOT NULL,
	source_data_format text         NOT NULL,
	-- Indexing state
	active             boolean      NOT NULL DEFAULT true,
	synced_at          timestamptz  NOT NULL,
	modified_at        timestamptz  NOT NULL,
	inaccessible_since timestamptz,
	CONSTRAINT program_uid_format CHECK (uid ~ '^[0-9a-z]{16}$'),
	CONSTRAINT program_id_type UNIQUE (id, type),
	CONSTRAINT program_movie_columns CHECK (
		type = 'movie' OR (date_published IS NULL AND duration IS NULL)
	),
	CONSTRAINT program_series_columns CHECK (
		type = 'tv_series' OR (
			start_date IS NULL AND end_date IS NULL
			AND number_of_seasons IS NULL AND number_of_episodes IS NULL
		)
	),
	CONSTRAINT program_age_rating_range CHECK (age_rating >= 0)
);

CREATE INDEX program_source_type ON program (source_id, type);

-- Keyset pagination of program lists ordered by title
CREATE INDEX program_title_order ON program ((lower(title) COLLATE "C"), uri);
CREATE INDEX program_source_title_order ON program (source_id, (lower(title) COLLATE "C"), uri);

CREATE TABLE genre (
	id    integer GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
	slug  text    NOT NULL UNIQUE,
	title text    NOT NULL
);

-- People are deduplicated per source only, by the source's own identifier
-- or by the normalized name if the source does not provide any
CREATE TABLE person (
	id        integer  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
	uid       text     NOT NULL UNIQUE,
	source_id smallint NOT NULL REFERENCES source (id),
	key       text     NOT NULL,
	name      text     NOT NULL,
	CONSTRAINT person_uid_format CHECK (uid ~ '^[0-9a-z]{16}$'),
	CONSTRAINT person_source_key UNIQUE (source_id, key)
);

-- ISO 3166-1 alpha-2 codes for current countries, ISO 3166-3 for former ones,
-- ZZ for an unknown country. Aliases are stored normalized.
CREATE TABLE country (
	code    text   NOT NULL PRIMARY KEY,
	title   text   NOT NULL,
	aliases text[] NOT NULL DEFAULT '{}',
	CONSTRAINT country_code_format CHECK (code ~ '^[A-Z]{2}([A-Z]{2})?$')
);

CREATE TABLE program_genre (
	program_id bigint  NOT NULL REFERENCES program (id) ON DELETE CASCADE,
	genre_id   integer NOT NULL REFERENCES genre (id),
	PRIMARY KEY (program_id, genre_id)
);

CREATE TABLE program_country (
	program_id   bigint NOT NULL REFERENCES program (id) ON DELETE CASCADE,
	country_code text   NOT NULL REFERENCES country (code),
	PRIMARY KEY (program_id, country_code)
);

CREATE TABLE program_credit (
	program_id bigint      NOT NULL REFERENCES program (id) ON DELETE CASCADE,
	role       credit_role NOT NULL,
	person_id  integer     NOT NULL REFERENCES person (id),
	position   smallint    NOT NULL,
	PRIMARY KEY (program_id, role, person_id)
);

-- Revisit queue: one row per tracked thing (sitemap, program, maintenance of a source).
-- Rows are permanent and only ever rescheduled. See README.md, Scheduling.
CREATE TYPE tracked_status AS ENUM (
	'active',   -- Scheduled normally
	'inactive', -- Removed from its listing (e.g. sitemap), reactivated automatically when it reappears
	'disabled'  -- Disabled by hand, only a manual change enables it again
);

CREATE TABLE tracked_entry (
	id                bigint           GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
	source_id         smallint         NOT NULL REFERENCES source (id),
	-- Handler kind, e.g. sitemap_movie, movie, tv_series, maintenance
	kind              text             NOT NULL,
	-- NULL for entries without a URL (maintenance)
	uri               text,
	-- The entity the entry is about (e.g. program.id), depends on the kind
	ref_id            bigint,
	-- The entry (e.g. sitemap) that emitted this one, removals are swept per parent
	parent_id         bigint           REFERENCES tracked_entry (id) ON DELETE SET NULL,
	-- Group the priors and the maximum interval come from, set by the handler
	class             text             NOT NULL,
	status            tracked_status   NOT NULL DEFAULT 'active',
	-- When the entry is due. Also the lease of a claimed entry and its fencing token.
	scheduled_at      timestamptz      NOT NULL,
	-- NULL = never fetched
	last_fetched_at   timestamptz,
	first_seen_at     timestamptz      NOT NULL DEFAULT now(),
	-- Claims since the last success, consecutive failures
	attempts          integer          NOT NULL DEFAULT 0,
	fail_count        integer          NOT NULL DEFAULT 0,
	-- Learning, decayed counters: observations (fetches after the first one), changes and
	-- observed time (seconds) for the change rate, trials and hits of the lastmod hints for the
	-- hint trust
	observations      double precision NOT NULL DEFAULT 0,
	changes           double precision NOT NULL DEFAULT 0,
	exposure          double precision NOT NULL DEFAULT 0,
	hint_trials       double precision NOT NULL DEFAULT 0,
	hint_hits         double precision NOT NULL DEFAULT 0,
	hint_pending      boolean          NOT NULL DEFAULT false,
	last_fetch_hinted boolean          NOT NULL DEFAULT false,
	last_lastmod      timestamptz,
	CONSTRAINT tracked_entry_identity UNIQUE NULLS NOT DISTINCT (source_id, kind, uri),
	CONSTRAINT tracked_entry_counters CHECK (
		attempts >= 0 AND fail_count >= 0 AND observations >= 0 AND changes >= 0 AND exposure >= 0
		AND hint_trials >= 0 AND hint_hits >= 0
	)
);

-- Claiming: due entries that were fetched before, and never fetched ones
CREATE INDEX tracked_entry_due ON tracked_entry (source_id, scheduled_at)
	WHERE status = 'active' AND last_fetched_at IS NOT NULL;
CREATE INDEX tracked_entry_fresh ON tracked_entry (source_id, scheduled_at)
	WHERE status = 'active' AND last_fetched_at IS NULL;
CREATE INDEX tracked_entry_parent ON tracked_entry (parent_id);

-- Per source. The budget, concurrency and minimum interval are set by hand (see README.md),
-- the rest is learned by the maintenance.
CREATE TABLE source_stats (
	source_id       smallint         NOT NULL PRIMARY KEY REFERENCES source (id),
	budget_per_hour double precision NOT NULL DEFAULT 60,
	max_concurrency integer          NOT NULL DEFAULT 1,
	i_min           interval         NOT NULL DEFAULT '1 hour',
	-- Revisit interval in units of the mean time between changes
	n               double precision NOT NULL DEFAULT 0.5,
	-- Scale of the maximum intervals, > 1 when the budget cannot pay for them
	s               double precision NOT NULL DEFAULT 1,
	lag             interval         NOT NULL DEFAULT '0',
	updated_at      timestamptz,
	CONSTRAINT source_stats_values CHECK (
		budget_per_hour > 0 AND max_concurrency >= 1 AND i_min > '0' AND n > 0 AND s >= 1
	)
);

-- Per source and class. The maximum interval is set by hand (NULL = inherit from the kind's
-- row, then the handler's default), the priors are learned by the maintenance.
CREATE TABLE class_stats (
	source_id    smallint         NOT NULL REFERENCES source (id),
	class        text             NOT NULL,
	i_max        interval,
	-- Changes per second
	lambda_prior double precision,
	trust_prior  double precision,
	sample_count integer          NOT NULL DEFAULT 0,
	updated_at   timestamptz,
	PRIMARY KEY (source_id, class),
	CONSTRAINT class_stats_values CHECK (
		(i_max IS NULL OR i_max > '0')
		AND (lambda_prior IS NULL OR lambda_prior > 0)
		AND (trust_prior IS NULL OR trust_prior BETWEEN 0 AND 1)
	)
);
