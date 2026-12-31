#!/usr/bin/env bash
# Promotes an existing account to platform administrator (persona 2).
#
# Usage: scripts/promote-admin.sh <email> [--yes]
#
# The local stack (docker compose) stores accounts in PostgreSQL; this script sets users.role to
# ADMIN so the account sees the Admin menu (Usage dashboard, AI providers, Admin settings).
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

EMAIL="${1:-}"
ASSUME_YES="${2:-}"
if [ -z "$EMAIL" ]; then
  echo "Usage: scripts/promote-admin.sh <email> [--yes]" >&2
  exit 1
fi
if ! docker info >/dev/null 2>&1; then
  echo "Docker daemon is not available." >&2
  exit 1
fi

env_value() {
  grep -E "^$1=" .env 2>/dev/null | head -1 | cut -d= -f2- || true
}
DB_NAME="$(env_value POSTGRES_DB)"; DB_NAME="${DB_NAME:-yippilo}"
DB_USER="$(env_value POSTGRES_USER)"; DB_USER="${DB_USER:-yippilo}"

if [ "$ASSUME_YES" != "--yes" ]; then
  printf "Promote %s to platform administrator (users.role = ADMIN)? [y/N] " "$EMAIL"
  read -r answer
  case "$answer" in
    y|Y|yes|YES) ;;
    *) echo "Aborted."; exit 1 ;;
  esac
fi

UPDATED=$(docker compose exec -T postgres psql -U "$DB_USER" -d "$DB_NAME" -tAc \
  "UPDATE users SET role = 'ADMIN', updated_at = now() WHERE lower(email) = lower('${EMAIL//\'/\'\'}') RETURNING id")
if [ -z "$UPDATED" ]; then
  echo "No account with email $EMAIL" >&2
  exit 1
fi
echo "Promoted $EMAIL (user id $UPDATED) to ADMIN. The account sees the Admin menu after signing in again."
