#!/usr/bin/env bash
# Restores a local backup created by scripts/backup.sh.
#
# Usage: scripts/restore.sh <database.dump> [seaweedfs.tar.gz] [--yes]
#
# The database restore replaces the current schema content (pg_restore --clean --if-exists). The
# object-store restore stops SeaweedFS, replaces /data and starts it again. Stop the API/worker
# containers first (docker compose stop api worker) so no writes race the restore.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

ASSUME_YES=""
DB_FILE=""
OBJECTS_FILE=""
for arg in "$@"; do
  case "$arg" in
    --yes) ASSUME_YES="--yes" ;;
    *) if [ -z "$DB_FILE" ]; then DB_FILE="$arg"; else OBJECTS_FILE="$arg"; fi ;;
  esac
done

if [ -z "$DB_FILE" ] || [ ! -f "$DB_FILE" ]; then
  echo "Usage: scripts/restore.sh <database.dump> [seaweedfs.tar.gz] [--yes]" >&2
  exit 1
fi
if ! docker info >/dev/null 2>&1; then
  echo "Docker daemon is not available." >&2
  exit 1
fi

env_value() {
  grep -E "^$1=" .env | head -1 | cut -d= -f2- || true
}
DB_NAME="$(env_value POSTGRES_DB)"; DB_NAME="${DB_NAME:-yippilo}"
DB_USER="$(env_value POSTGRES_USER)"; DB_USER="${DB_USER:-yippilo}"

if [ "$ASSUME_YES" != "--yes" ]; then
  echo "This replaces the data in PostgreSQL database '$DB_NAME'${OBJECTS_FILE:+ and the SeaweedFS data directory}."
  read -r -p "Type RESTORE to continue: " answer
  if [ "$answer" != "RESTORE" ]; then
    echo "Restore cancelled."
    exit 1
  fi
fi

echo "Ensuring PostgreSQL is running ..."
docker compose -f compose.yaml up -d postgres >/dev/null

echo "Restoring database from $DB_FILE ..."
docker cp "$DB_FILE" yippilo-db:/tmp/yippilo-restore.dump
docker exec yippilo-db pg_restore -U "$DB_USER" -d "$DB_NAME" --clean --if-exists --no-owner \
  /tmp/yippilo-restore.dump || {
    status=$?
    # pg_restore reports non-zero when --clean hits objects that do not exist yet; verify the schema.
    echo "pg_restore exited with status $status; verifying tables ..." >&2
    tables="$(docker exec yippilo-db psql -U "$DB_USER" -d "$DB_NAME" -At -c \
      "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public';")"
    if [ "${tables:-0}" -lt 10 ]; then
      echo "Restore verification failed: only ${tables:-0} tables present." >&2
      exit 1
    fi
  }
docker exec yippilo-db rm -f /tmp/yippilo-restore.dump

if [ -n "$OBJECTS_FILE" ]; then
  if [ ! -f "$OBJECTS_FILE" ]; then
    echo "Objects archive not found: $OBJECTS_FILE" >&2
    exit 1
  fi
  echo "Restoring SeaweedFS object store from $OBJECTS_FILE ..."
  docker compose -f compose.yaml stop seaweedfs >/dev/null || true
  tmpdir="$(mktemp -d)"
  tar xzf "$OBJECTS_FILE" -C "$tmpdir"
  # Copy inside a helper container that mounts the real volume, then normalise ownership: copying
  # from the host can leave files owned by another uid and SeaweedFS then fails with
  # "permission denied" on its raft snapshot directory.
  volume="$(docker volume ls --format '{{.Name}}' | grep -E 'yippilo-seaweedfs$' | head -1)"
  volume="${volume:-yippilo-studio_yippilo-seaweedfs}"
  docker run --rm \
    -v "${volume}:/data" -v "${tmpdir}/data:/incoming:ro" postgres:19 \
    sh -c 'rm -rf /data/* /data/.[!.]* 2>/dev/null || true; cp -a /incoming/. /data/; chown -R 0:0 /data'
  rm -rf "$tmpdir"
  docker compose -f compose.yaml up -d seaweedfs >/dev/null
fi

echo "Restore complete. Start the remaining services with: scripts/local-up.sh"
