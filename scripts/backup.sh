#!/usr/bin/env bash
# Backs up the local stack: PostgreSQL (custom-format pg_dump), the SeaweedFS object store data and
# the local .env (contains APP_ENCRYPTION_KEY and the local admin bootstrap password).
# Backups are written to ./backups and are NOT encrypted — store them securely and never commit them.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

if ! docker info >/dev/null 2>&1; then
  echo "Docker daemon is not available. Start Docker Desktop/Engine and retry." >&2
  exit 1
fi
if [ ! -f .env ]; then
  echo ".env not found. Run scripts/local-up.sh first." >&2
  exit 1
fi

env_value() {
  grep -E "^$1=" .env | head -1 | cut -d= -f2- || true
}

DB_NAME="$(env_value POSTGRES_DB)"; DB_NAME="${DB_NAME:-yippilo}"
DB_USER="$(env_value POSTGRES_USER)"; DB_USER="${DB_USER:-yippilo}"

mkdir -p backups
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
DUMP_FILE="backups/yippilo-db-${STAMP}.dump"

if ! docker ps --format '{{.Names}}' | grep -qx 'yippilo-db'; then
  echo "PostgreSQL container (yippilo-db) is not running. Start the stack with scripts/local-up.sh." >&2
  exit 1
fi

echo "Backing up PostgreSQL database '$DB_NAME' ..."
docker exec yippilo-db pg_dump -U "$DB_USER" -d "$DB_NAME" --format=custom --file="/tmp/yippilo-${STAMP}.dump"
docker cp "yippilo-db:/tmp/yippilo-${STAMP}.dump" "$DUMP_FILE"
docker exec yippilo-db rm -f "/tmp/yippilo-${STAMP}.dump"

echo "Backing up SeaweedFS object store ..."
OBJECTS_FILE="backups/yippilo-seaweedfs-${STAMP}.tar.gz"
if docker ps --format '{{.Names}}' | grep -qx 'yippilo-storage'; then
  tmpdir="$(mktemp -d)"
  docker cp yippilo-storage:/data "$tmpdir/data"
  tar czf "$OBJECTS_FILE" -C "$tmpdir" data
  rm -rf "$tmpdir"
else
  echo "SeaweedFS container (yippilo-storage) is not running; skipping object storage." >&2
  OBJECTS_FILE=""
fi

echo "Backing up .env (contains secrets) ..."
ENV_FILE="backups/yippilo-env-${STAMP}"
cp -p .env "$ENV_FILE"
chmod 600 "$ENV_FILE"

echo "Backup complete (store securely, do not commit):"
echo "  database:   $DUMP_FILE"
[ -n "$OBJECTS_FILE" ] && echo "  objects:    $OBJECTS_FILE"
echo "  env file:   $ENV_FILE"
echo "Restore with: scripts/restore.sh $DUMP_FILE [${OBJECTS_FILE:-<objects.tar.gz>}]"
