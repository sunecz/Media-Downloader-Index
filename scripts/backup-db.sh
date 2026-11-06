#!/usr/bin/env bash
set -eu

# Creates a compressed custom-format dump of the database in the given directory.
# Restore with: pg_restore --clean --if-exists -d <db> <file>

OUT_DIR=${1:-}

if [ -z "$OUT_DIR" ]; then
	echo "Usage: $0 <output-dir>"
	exit 1
fi

source .envrc

mkdir -p "$OUT_DIR"
FILE="$OUT_DIR/mdi_$(date -u +%Y-%m-%d_%H-%M-%S).dump"

docker exec mdi-postgres pg_dump -Fc -U "$POSTGRES_USER" -d "$POSTGRES_DB" > "$FILE"
echo "Backup created: $FILE"
