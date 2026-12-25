#!/usr/bin/env bash
# Applies the idempotent local development seed to the running PostgreSQL container.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

if [ -f .env ]; then
  set -a
  # shellcheck disable=SC1091
  . ./.env
  set +a
fi

docker compose -f compose.yaml exec -T postgres \
  psql -v ON_ERROR_STOP=1 -U "${POSTGRES_USER:-yippilo}" -d "${POSTGRES_DB:-yippilo}" \
  < scripts/sql/seed-local.sql

echo "Local seed applied."
