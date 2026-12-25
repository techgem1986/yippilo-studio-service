#!/usr/bin/env bash
# Stops the local stack. Pass --volumes to also remove local data volumes.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

docker compose -f compose.yaml down "$@"
