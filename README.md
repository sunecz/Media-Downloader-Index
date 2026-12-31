# Media Downloader Index
Simple Java application for indexing media-related data, mainly created for the purpose to be used by [Media Downloader](https://github.com/sunecz/Media-Downloader/).

The project uses:
- [Maven](https://maven.apache.org/)
- [Spring Boot](https://spring.io/projects/spring-boot)
- [PostgreSQL](https://www.postgresql.org/)
- [jOOQ](https://www.jooq.org/)
- [Flyway](https://github.com/flyway/flyway)

## Supported websites
- [Prima+](https://www.iprima.cz/)
- [Oneplay](https://www.oneplay.cz/)
- [Česká televize](https://www.ceskatelevize.cz/ivysilani/)
- [Voyo (Markíza)](https://voyo.markiza.sk/)
- [STVR](https://www.stvr.sk/televizia/archiv) (the television archive)
- [TV Nova](https://tv.nova.cz/), [TV Markíza](https://www.markiza.sk/relacie), [TN.cz](https://tn.nova.cz/videa)
- [TV Barrandov](https://barrandov.tv/porady/), [Primadoma.tv](https://primadoma.tv/porady), [Autosalon.tv](https://autosalon.tv/)
- [Stream.cz](https://www.stream.cz/), [JOJ Play](https://play.joj.sk/)

Websites without a sitemap of their programs list them from their program page or API, as the websites' engines of Media Downloader do.

## Project structure
The project consists of 3 main parts:
- **Application**
	- All source files are located in the `app` directory.
	- There is the `core` module and one module per website in `plugins`, named after the website's engine in Media Downloader.
	- Docker files are in the `app` and `docker/app` directories.
- **Country proxies**
	- One shared WireGuard + Squid stack in `docker/proxy`, run once per country.
	- There are currently 2 countries predefined: `CZ`, `SK`.
	- Using proxies requires further configuration, for more information see [Country proxies](#country-proxies) section.
- **Database**
	- PostgreSQL, the Docker Compose file is in the `docker/db` directory.
	- The schema is managed by Flyway migrations in `app/core/src/main/resources/db/migration`, applied automatically when the application starts.

## Building the application
Use the Maven Wrapper (pinned Maven version, requires JDK 25) to build the application files:

	app/mvnw -f app/pom.xml clean package

Files are then available in `app/dist` directory:
- `core.jar` - the application itself (runnable fat JAR)
- `plugins/*.jar` - JAR files of plugins (these are loaded at runtime by the application)

Tests use [Testcontainers](https://testcontainers.com/) and require Docker.

### Database schema and jOOQ classes
The jOOQ classes in `app/core/src/generated/java` are generated from the Flyway migrations and committed, so that building the application does not require a database. After changing the migrations, regenerate them (requires Docker):

	app/mvnw -f app/core/pom.xml -Pjooq-codegen generate-sources

Countries and their aliases are seeded by the repeatable migration `R__countries.sql`. To recognize a new country name (unknown names are logged and stored as `ZZ`), add its normalized alias there.

## Running the application
You can use the `run.sh` script to run the application. However, it requires a little bit of setup first.

### Docker network
The Docker containers are all running in the same external Docker network `net-mdi`. First, create it by running:

	docker network create net-mdi

### Environment variables
The script requires a `.envrc` file with the following environment variables:

	export PROXY_CZ_ENV_FILE="./docker/proxy/cz/.env" # CZ proxy env file, see Country proxies
	export PROXY_SK_ENV_FILE="./docker/proxy/sk/.env" # SK proxy env file, see Country proxies

	export POSTGRES_DB="mdi"                      # PostgreSQL database (will be created automatically)
	export POSTGRES_USER="mdi"                    # PostgreSQL user
	export POSTGRES_PASSWORD="password"           # PostgreSQL password
	export POSTGRES_PORT=5432                     # PostgreSQL local port

	export APP_DB_URL="jdbc:postgresql://mdi-db:5432/mdi" # JDBC URL used by the application (use localhost:$POSTGRES_PORT when running locally)
	export APP_DB_USER="mdi"                      # PostgreSQL user (the same as the $POSTGRES_USER)
	export APP_DB_PASS="password"                 # PostgreSQL password (the same as the $POSTGRES_PASSWORD)
	export APP_DB_POOL_SIZE=20                    # Optional: DB connection pool size, about one per source plus spare (default 20)
	export APP_STORAGE_DIR="/storage"             # Path to a storage directory used by the application (for temporary files, etc.)
	export APP_PROXY_CZ="http://proxy-cz:3128"    # CZ proxy URI used by the application (use localhost:8001 when running locally, proxy-cz:3128 when running in Docker)
	export APP_PROXY_SK="http://proxy-sk:3128"    # SK proxy URI used by the application (use localhost:8002 when running locally, proxy-sk:3128 when running in Docker)
	export APP_ARCHIVE="on"                       # Optional: record archive snapshots, see Archive (on, off; default off)
	export APP_ARCHIVE_DIR=""                     # Optional: archive directory (default $APP_STORAGE_DIR/archive)
	export APP_INITIAL_RUN="normal"               # Optional: action on start, see Archive (normal, full, reindex; default normal)

### Archive
With `APP_ARCHIVE=on`, the data obtained while extracting an entity are saved as one ZIP snapshot per entity, e.g. the raw responses as `web/N.meta` (request, status, headers) and `web/N.body`. A snapshot is replaced only on a successful sync, so a failed or inaccessible entity keeps its last good one. Saving is asynchronous and best effort.

GET and POST requests are archived, matched by URL and, for POST, by body (stored as `web/N.req`, in-memory bodies up to 1 MiB). Headers are not part of the match, so a [payload](#listing-payload) that changed since the recording makes a POST miss.

`APP_INITIAL_RUN` sets an action run once on start, before the worker (see [Scheduling](#scheduling)):
- `normal`: none.
- `full`: makes all active entries due, refetched at the budget pace (e.g. to fill the archive).
- `reindex`: re-extracts all active archived entries from their snapshots, without requests, keeping the scheduling and the sync state.

### Country proxies
All countries share `docker/proxy` (WireGuard + Squid). Each runs as its own Docker Compose project with its own env file (for `run.sh`, set by `PROXY_CZ_ENV_FILE`, `PROXY_SK_ENV_FILE` in `.envrc`), see `docker/proxy/.env.example`:
- `CONTAINER_NAME`: container name and hostname in `net-mdi`, must match `APP_PROXY_*`.
- `PROXY_PORT`: local port.
- `HOST_WG0_CONF`: WireGuard configuration path, absolute or relative to `docker/proxy` (not to the env file).
- `TUNNEL_CHECK_URL`: optional, health check URL.

`.envrc` must not export these, as the shell environment takes precedence.

The WireGuard configuration can be obtained from a VPN provider or written for your own WireGuard server, see [WireGuard official website](https://www.wireguard.com/). It must contain the kill switch, see `docker/proxy/wg0.conf.example`.

#### Kill switch & DNS
Requests never leave with the server's own IP address:
1. The kill switch in `wg0.conf` rejects outgoing packets not going through the tunnel, except replies to incoming connections.
2. Squid starts only once the tunnel passes the health check and stops when `wg0` disappears.

Squid resolves DNS via Quad9, through the tunnel, never via Docker's resolver. It also refuses private destinations, e.g. other containers.

Each plugin may, or may not use a proxy. Proxies are used for hiding the IP address of the actual server making the requests.

If you want to disable the usage of proxies, you have to disable it in the code of each plugin. For example, for Prima+ you can disable it by changing the following line:
```diff
-       private static final Web.Proxy PROXY = Proxies.CZ;
+       private static final Web.Proxy PROXY = Proxies.NONE;
```
(in the `Requests` class of each plugin, e.g. `sune.app.mediadown.index.plugin.iprima.Requests`)

### Running the script
You can run the script as follows:

	./run.sh GROUP COMMAND [ARGS]

where:
- `GROUP` is one of: `app`, `db`, `proxy-cz`, `proxy-sk`.
- `COMMAND` is one of: `start`, `stop`.
- `ARGS` are optional args passed to the `docker compose` command, e.g. `--build` or `-d`.

### Backups
Back up the database (a `pg_dump` custom-format file):

	./scripts/backup-db.sh OUTPUT_DIR

Restore it, with the application stopped:

	./scripts/restore-db.sh FILE

Always restore with the script: it keeps the dataset version from going backwards.

## Scheduling
Every indexed thing (a sitemap, a program, a source's maintenance) is a permanent row in `tracked_entry`, only ever rescheduled. A single worker processes the due entries continuously:
- An entry is due once its `scheduled_at` passed. Claiming leases it for 10 minutes; a crashed worker's entries become due again.
- Each source runs on its own, so a slow source delays only itself. It has `max_concurrency` slots and claims due entries whenever slots are free, as many as are free.
- Fetches are paced by the source's budget. Previously fetched and never fetched entries are claimed alternately.
- An idle source sleeps until a slot frees, its budget allows a fetch or its next entry is due, at most 60 seconds. Changes to `tracked_entry` or `source_stats` made by hand are noticed within that time.
- Each fetch teaches the entry's change rate, which plans its next fetch: frequently changing entries are revisited often, unchanging ones rarely.
- A listing (a sitemap, or the program page or API of a website without one) is an entry whose URLs are its children: new ones are added due now, removed ones become `inactive` (their programs deactivated) and return when listed again. Changes in a listing are [hints](#hints).
- Each source's maintenance (every 15 minutes) learns the class priors, fits the intervals to the budget and bumps the dataset version on changes.

The application can be stopped at any time and continues where it left off.

### Programs
`program.availability` is the best way to watch a program, shared by all sources: `vod` (on demand, in any tier, paid ones included) > `epg` (only as a broadcast listed in the TV guide) > `unavailable`. NULL means unknown. The source's raw signals stay in `extra`.

A program's class is `<kind>:<lifecycle>:<age>`, e.g. `movie:old` or `tv_series:running:young`. Programs that cannot be watched on demand are `<kind>:epg:<age>` or `<kind>:unavailable:<age>`, revisited at most every 60 days. The age (`young` < 7 days, `recent` < 60 days, `old`) counts from the publication or start date, else from the discovery.

STVR's pages are all series in their data, so the type comes from the page's genres: a program in the `Filmy` genre is a movie, anything else a series (documentary films and concerts included). Its entries are of kind `program`, and a movie has no episodes entry, its parts (the show's episodes, if more than one) are kept in its `extra.parts`, oldest first. A program changes its type in place (its ID and UID stay) and the entry of its episodes follows, activated for a series and deactivated for a movie. A series with stored episodes can become a movie only if the handler replaces them (`ProgramEntryHandler.replaceEpisodes(true)`, set for STVR), which removes the episodes. Otherwise the program is skipped with a warning.

### Episodes
The episodes of a TV series are listed by the source's own API or pages and stored flat in `episode`. `season` and `number` are what the source states or the episode's title says (otherwise NULL), except that numbered episodes of a show that states no season at all get season 1, marked `extra.seasonAssumed`, and `availability` is the lowest level that plays the episode: `free` (anyone), `account` (a signed-in user), `paid` (a subscription), `unavailable` (listed but not playable, e.g. not yet broadcast). NULL is unknown. Only `free`, `account` and `paid` episodes are meant to be shown. No source needs an account to be listed.

Each series has an entry of its own for its episodes (kind `episodes`, the program's URI with `#episodes`), made when the program is fetched, besides the program's entry. It has its own schedule and `tracked_entry.state`, where a pass in flight is kept. A claim reads at most 10 pages, then the pass continues in the next claim at once, from the state, so one claim costs one permit of the budget per 10 pages and a pass over a long series is spread over claims. Nothing but the state is kept in memory, a crash repeats the last claim.

A pass is either `FULL` (all the episodes) or `INCREMENTAL` (the newest first, up to the first page of already stored ones, only for the sources that list newest first: ČT, Nova, Markíza, TN.cz, Prima Doma, Autosalon, Stream.cz, Oneplay, STVR, TV Barrandov). The first pass is `FULL`, and so is every pass after 7 days from the last complete `FULL` one (`state.fullAt`), or after 30 days if that one read over 100 pages (`state.fullPages`), as it is costly. Every episode a pass sees is stamped (`episode.synced_at`), and only at the end of a `FULL` pass the stored ones it did not see are deactivated, so the episodes do not change in the meantime. A pass that saw no episode deactivates nothing. A pass of more than 2000 pages is abandoned. A failed claim keeps the state and is retried with the entry's backoff. When the program is deactivated, so is its episodes entry and its state is reset, the next pass after its return is `FULL`.

TV Barrandov has no episodes on its website, they are the videos of its YouTube channel titled `Show (year/number)`, one list for all the shows, without dates (the lists only give the age). So it has a single `episodes` entry (of its programs page) instead, whose position is the channel's continuation token and which assigns the videos to the programs by the show's title, the active ones first.

JOJ Play tags a video with each series page it belongs to, e.g. a show and the page of one of its seasons, while an episode is stored once. It belongs to the active series with the most seasons, then the oldest (`extra.created`), then the one of the lowest ID, so the order of the passes does not matter. The tags are kept in the episode's `extra.seriesTags`, and when a series is deactivated, the others of its tags are listed at once to take its episodes over.

Primadoma.tv lists some videos on two programs, mostly a show and Receptář, which gathers the videos of others. A show takes such a video from Receptář, Receptář never takes it back, and otherwise the program that has it keeps it.

iPrima's subdomain programs are not in the API of the main site, their episodes are read from the list on their page, unless a series of `www.iprima.cz` with the same name has episodes. Bonuses are not listed.

The source's own signals are in `episode.extra`, the same way as for programs: `ids` for identifiers, `group` for the source's name of the season or section (e.g. `Epizody`, `3. série`), `ageRating` and other source-specific ones. Stream.cz lists a show's `Epizody` tag, or else its season tags, so bonuses and the like are left out, and a show without them is listed whole.

The archive keeps the pages of a pass in one snapshot of the episodes entry, appended by each claim. A reindex replays the whole pass in one go from a complete snapshot, and only adds or updates the episodes.

### Settings
Set by hand, everything else is learned. Defaults are created on start.

`source_stats`, per source:
- `budget_per_hour`: fetches per hour (default 60), a ceiling.
- `max_concurrency`: concurrent fetches (default 1).
- `i_min`: minimum interval (default 1 hour).

`class_stats`, per class (rows created by the maintenance). Set on a class (e.g. `movie:old`) or on its kind (e.g. `movie`, inherited by its classes):
- `i_max`: maximum interval (default 30 days for programs, 60 days for the `epg` and `unavailable` classes, 1 day for sitemaps).
- `hint_miss_weight`: how much a fruitless hint counts against the hints, 0 to 1 (default 1), see [Hints](#hints).
- `hint_max_delay`: the most a hinted entry waits after the change (default no limit), see [Hints](#hints).

For example:

	UPDATE source_stats SET budget_per_hour = 120 WHERE source_id = <source>;
	INSERT INTO class_stats (source_id, class, i_max) VALUES (<source>, 'movie:old', '180 days')
		ON CONFLICT (source_id, class) DO UPDATE SET i_max = EXCLUDED.i_max;

Changes apply from the next batch.

### Listing payload
A listing may give each child a payload (`tracked_entry.payload`), read by its handler as `EntryContext.payload()`. It is a JSON object with optional keys:
- `method`: `GET` (default) or `POST`.
- `headers`: added to the request, `{"Name": "value"}` or `{"Name": ["value", ...]}`.
- `content`: the POST body, sent as is. Its type is the `Content-Type` header, `application/json` by default.
- `data`: for the hydrator, never sent.

The default hydrator applies the request keys to the page request. An empty payload clears a stored one. A changed payload pulls an idle child in; a child being fetched keeps the old one until its next fetch.

Extracted data derive only from `source_data`, so what is needed from `data` must be copied into it while fetching.

### Hints
A listing may give each entry a change signal: an opaque version, optionally with the change time (sitemaps use `lastmod` for both). A changed version is a hint if the entry was fetched before and the change, when its time is known, is newer than that fetch. A changed [payload](#listing-payload) is not a hint.

An entry is due once the chance that it changed reaches `1 - e^(-n)` (26% at `n = 0.3`). A hint adds its trust to that chance: if the trust alone reaches it, the entry is due at the change time (or now), otherwise sooner than its regular schedule. A hint never delays an entry, and the less budget is left, the fewer hints are fetched at once.

The trust is learned per entry from how often its hints were right. Changes not reflected in the extracted data make hints look wrong; lower `hint_miss_weight` to count such misses less (0 ignores them):

	UPDATE class_stats SET hint_miss_weight = 0.1 WHERE source_id = <source> AND class = '<kind>';

The weight applies at once, past hints included.

`hint_max_delay` limits the wait whatever the trust, and changes neither the learning nor the unhinted schedule. It applies to hints arriving after it is set. The listing must be fetched often enough to see them (its `i_max`):

	UPDATE class_stats SET hint_max_delay = '2 hours' WHERE source_id = <source> AND class LIKE '%:unavailable:%';

Hints and the change rate count from `last_observed_at`, the last fetch the learning counted, while `last_fetched_at` is the last fetch of any kind.

### Expected changes
A page may announce when its data change, e.g. a ČT program becoming playable on a date (`tracked_entry.expected_change_at`). The entry is then due shortly after that time, at the latest. If the data have not changed yet, it is retried with growing gaps (1 minute to 1 hour) for 24 hours, then the regular schedule takes over. The retries only move `scheduled_at`: the whole window counts as one fetch for the learning and the hints.

### Health
Learned per source in `source_stats`, logged by each maintenance:
- `n`: the revisit interval in units of an entry's mean time between changes, i.e. the chance it changed when fetched (`0.3` ≈ 26%, `1` ≈ 63%). At least `0.3`.
- `s`: the stretch of the maximum intervals when the budget cannot pay for them (up to 365 days).
- `lag`: how long the oldest due entry is overdue.

`n > 1` or `s > 1` means the budget is too small. `n` at `0.3` means spare budget, left unused.

### Entries
Disable an entry, so it is never fetched, even if listed:

	UPDATE tracked_entry SET status = 'disabled' WHERE uri = '...';

Enable it with `status = 'active', scheduled_at = now()`.
