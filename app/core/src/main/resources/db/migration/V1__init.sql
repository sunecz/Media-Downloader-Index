-- Countries are seeded by R__countries.sql.
-- After changing the schema, regenerate the jOOQ classes (see README.md).

CREATE TYPE program_type AS ENUM ('movie', 'tv_series');

-- Values are named as the respective schema.org properties
CREATE TYPE credit_role AS ENUM ('actor', 'director');

-- Version of the dataset, incremented whenever the dataset changes
CREATE TABLE dataset_meta (
	id      smallint NOT NULL PRIMARY KEY,
	version integer  NOT NULL,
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
