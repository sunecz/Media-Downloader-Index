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

## Project structure
The project consists of 3 main parts:
- **Application**
	- All source files are located in the `app` directory.
	- There are currently 2 Maven modules: `core` and `plugins/iprima`.
	- Docker files are in the `app` and `docker/app` directories.
- **Country proxies**
	- Each country proxy is in its own subdirectory in the `docker/proxy` directory.
	- There are currently 2 countries predefined: `CZ`, `SK`.
	- Using proxies requires further configuration, for more information see [Country proxies](#country-proxies) section.
- **Database**
	- PostgreSQL, the Docker Compose file is in the `docker/db` directory.
	- The schema is managed by Flyway migrations in `app/core/src/main/resources/db/migration`, applied automatically when the application starts.

## Building the application
Use Maven to build the application files:

	mvn -f app/pom.xml clean package

Files are then available in `app/dist` directory:
- `core.jar` - the application itself (runnable fat JAR)
- `plugins/*.jar` - JAR files of plugins (these are loaded at runtime by the application)

Tests use [Testcontainers](https://testcontainers.com/) and require Docker.

### Database schema and jOOQ classes
The jOOQ classes in `app/core/src/generated/java` are generated from the Flyway migrations and committed, so that building the application does not require a database. After changing the migrations, regenerate them (requires Docker):

	mvn -f app/core/pom.xml -Pjooq-codegen generate-sources

Countries and their aliases are seeded by the repeatable migration `R__countries.sql`. To recognize a new country name (unknown names are logged and stored as `ZZ`), add its normalized alias there.

## Running the application
You can use the `run.sh` script to run the application. However, it requires a little bit of setup first.

### Docker network
The Docker containers are all running in the same external Docker network `net-mdi`. First, create it by running:

	docker network create net-mdi

### Environment variables
The script requires a `.envrc` file with the following environment variables:

	export PROXY_CZ_DIRECTORY="./docker/proxy/cz" # Path to CZ proxy files (keep it as-is)
	export PROXY_CZ_PORT=8001                     # CZ proxy local port

	export PROXY_SK_DIRECTORY="./docker/proxy/sk" # Path to SK proxy files (keep it as-is)
	export PROXY_SK_PORT=8002                     # SK proxy local port

	export POSTGRES_DB="mdi"                      # PostgreSQL database (will be created automatically)
	export POSTGRES_USER="mdi"                    # PostgreSQL user
	export POSTGRES_PASSWORD="password"           # PostgreSQL password
	export POSTGRES_PORT=5432                     # PostgreSQL local port

	export APP_DB_URL="jdbc:postgresql://mdi-postgres:5432/mdi" # JDBC URL used by the application (use localhost:$POSTGRES_PORT when running locally)
	export APP_DB_USER="mdi"                      # PostgreSQL user (the same as the $POSTGRES_USER)
	export APP_DB_PASS="password"                 # PostgreSQL password (the same as the $POSTGRES_PASSWORD)
	export APP_STORAGE_DIR="/storage"             # Path to a storage directory used by the application (for temporary files, etc.)
	export APP_SCHEDULER_CRON="0 30 */1 * * *"    # CRON expression for Spring Boot scheduler
	export APP_SCHEDULER_ZONE="UTC"               # Time zone for Spring Boot scheduler
	export APP_PROXY_CZ="http://proxy-cz:3128"    # CZ proxy URI used by the application (use localhost:$PROXY_CZ_PORT when running locally, proxy-cz:3128 when running in Docker)
	export APP_PROXY_SK="http://proxy-sk:3128"    # SK proxy URI used by the application (use localhost:$PROXY_SK_PORT when running locally, proxy-cz:3128 when running in Docker)
	export APP_ARCHIVE="on"                       # Optional: record archive snapshots, see Archive (on, off; default off)
	export APP_ARCHIVE_DIR=""                     # Optional: archive directory (default $APP_STORAGE_DIR/archive)
	export APP_INITIAL_RUN="normal"               # Optional: mode of the first run, see Archive (normal, full, reindex; default normal)

### Archive
With `APP_ARCHIVE=on`, the data obtained while extracting an entity are saved as one ZIP snapshot per entity, e.g. the raw responses as `web/N.meta` (request, status, headers) and `web/N.body`. A snapshot is replaced only on a successful sync, so a failed or inaccessible entity keeps its last good one. Saving is asynchronous and best effort.

`APP_INITIAL_RUN` sets the mode of the first run after start, later runs are `normal`:
- `normal`: syncs only the changed entities.
- `full`: syncs all entities, e.g. to fill the archive.
- `reindex`: syncs all entities of the last downloaded listings (e.g. sitemaps) from their snapshots, without any requests, skipping those without one. The sync state (synced at, inaccessible since, active) is kept.

### Country proxies
Running country proxies requires additional setup in the form of placing a `wg0.conf` WireGuard configuration file in the `docker/proxy/COUNTRY/wireguard` directory (where `COUNTRY` is e.g. `CZ` or `SK`).

You can obtain this file by downloading it from a VPN provider or by constructing it yourself when running your own WireGuard server. See [WireGuard official website](https://www.wireguard.com/) for more information.

Each plugin may, or may not use a proxy. Proxies are used for hiding the IP address of the actual server making the requests.

If you want to disable the usage of proxies, you have to disable it in the code of each plugin. For example, for Prima+ you can disable it by changing the following line:
```diff
-       private static final Web.Proxy PROXY = Proxies.CZ;
+       private static final Web.Proxy PROXY = Proxies.NONE;
```
(in `sune.app.mediadown.index.plugin.iprima.Requests:15`)

### Running the script
You can run the script as follows:

	./run.sh GROUPS COMMAND [ARGS]

where:
- `GROUPS` is at least one of: `app`, `db`, `proxy-cz`, `proxy-sk`. If specifying more than one, separate them by comma, e.g. `proxy-cz,proxy-sk`.
- `COMMAND` is one of: `start`, `stop`.
- `ARGS` are optional args passed to the `docker compose` command, e.g. `--build`.

### Backups
Create a backup of the database (a `pg_dump` custom-format file) by running:

	./scripts/backup-db.sh OUTPUT_DIR

Restore it with `pg_restore --clean --if-exists -d mdi FILE`.
