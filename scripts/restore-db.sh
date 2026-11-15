#!/usr/bin/env bash
set -eu

# Restores a dump created by backup-db.sh into the running database container. Stop the
# application first. The dataset version is set above both the previous and the restored one, so
# it never goes backwards.

FILE=${1:-}

if [ -z "$FILE" ] || [ ! -f "$FILE" ]; then
	echo "Usage: $0 <dump-file>"
	exit 1
fi

source .envrc

run_psql() {
	docker exec -i mdi-db psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" "$@"
}

# Empty if the database or the table does not exist yet
PREVIOUS=$(run_psql -tAc "SELECT version FROM dataset_meta" 2>/dev/null || true)

if ! [[ "$PREVIOUS" =~ ^[0-9]+$ ]]; then
	PREVIOUS=0
fi

echo "Dataset version before the restore: $PREVIOUS"

docker exec -i mdi-db pg_restore --clean --if-exists --no-owner \
	-U "$POSTGRES_USER" -d "$POSTGRES_DB" < "$FILE"

VERSION=$(run_psql -tAc "
	UPDATE dataset_meta
	SET version = GREATEST(version, $PREVIOUS) + 1,
		bumped_at = (SELECT max(modified_at) FROM program)
	RETURNING version
")

echo "Restored: $FILE"
echo "Dataset version after the restore: $VERSION"
