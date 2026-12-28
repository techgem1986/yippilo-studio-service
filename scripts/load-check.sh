#!/usr/bin/env bash
# Measures a repeatable latency baseline against the running local API (no external tools beyond
# curl/awk). This is a measurement helper for the MVP workload, not a service-level objective:
# record the numbers, compare before/after changes, and use them before adding caches or replicas.
#
# Usage: scripts/load-check.sh [iterations]
# Requires a running stack (scripts/local-up.sh) and the local admin password in .env.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

ITERATIONS="${1:-20}"
env_value() {
  grep -E "^$1=" .env | head -1 | cut -d= -f2- || true
}
API_PORT="$(env_value API_PORT)"; API_PORT="${API_PORT:-8080}"
BASE="http://localhost:${API_PORT}"
EMAIL="$(env_value YIPPILO_BOOTSTRAP_ADMIN_EMAIL)"; EMAIL="${EMAIL:-admin@yippilo.local}"
PASSWORD="$(env_value YIPPILO_BOOTSTRAP_ADMIN_PASSWORD)"

if ! curl -fsS -m 5 "${BASE}/actuator/health/readiness" >/dev/null; then
  echo "API is not ready at ${BASE}. Start the stack with scripts/local-up.sh." >&2
  exit 1
fi

cookie_jar="$(mktemp)"
trap 'rm -f "$cookie_jar"' EXIT

json_field() {
  # Reads a top-level or dotted JSON field from stdin without requiring jq.
  local field="$1"
  if command -v python3 >/dev/null 2>&1; then
    python3 -c "import json,sys; d=json.load(sys.stdin);
for part in '$field'.split('.'): d=d.get(part) if isinstance(d,dict) else None
print(d if d is not None else '')"
  else
    sed -n "s/.*\"${field##*.}\"[[:space:]]*:[[:space:]]*\"\{0,1\}\([^\",}]*\)\"\{0,1\}.*/\1/p" | head -1
  fi
}

status_line=""
if [ -n "$PASSWORD" ]; then
  session="$(curl -fsS -c "$cookie_jar" "${BASE}/api/v1/auth/session")"
  token="$(printf '%s' "$session" | json_field csrfToken)"
  status_line="$(curl -s -o /dev/null -w '%{http_code}' -b "$cookie_jar" -c "$cookie_jar" \
    -H 'Content-Type: application/json' -H "X-XSRF-TOKEN: ${token}" \
    -d "{\"email\":\"${EMAIL}\",\"password\":\"${PASSWORD}\"}" "${BASE}/api/v1/auth/login")"
  if [ "$status_line" != "200" ]; then
    echo "Login failed (HTTP ${status_line}); set YIPPILO_BOOTSTRAP_ADMIN_PASSWORD in .env." >&2
    exit 1
  fi
  workspaces="$(curl -fsS -b "$cookie_jar" "${BASE}/api/v1/workspaces")"
  workspace_id="$(printf '%s' "$workspaces" | json_field items.0.id)"
  if [ -z "$workspace_id" ]; then
    workspace_id="$(printf '%s' "$workspaces" | sed -n 's/.*"id"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' | head -1)"
  fi
fi

measure() {
  local name="$1" path="$2" auth="$3"
  local samples=""
  for _ in $(seq 1 "$ITERATIONS"); do
    local args=(-s -o /dev/null -w '%{time_total}\n' -m 15)
    if [ "$auth" = "auth" ]; then
      args+=(-b "$cookie_jar" -H "X-Workspace-Id: ${workspace_id}")
    fi
    samples+="$(curl "${args[@]}" "${BASE}${path}" || echo 15.0)"$'\n'
  done
  printf '%s' "$samples" | sort -g | awk -v name="$name" '
    { v[NR]=$1; sum+=$1 }
    END {
      if (NR == 0) { exit }
      idx = int(NR * 0.95); if (idx < 1) idx = 1; if (idx > NR) idx = NR
      printf "%-42s n=%-3d min=%.0fms avg=%.0fms p95=%.0fms\n", name, NR, v[1]*1000, (sum/NR)*1000, v[idx]*1000
    }'
}

echo "Latency baseline against ${BASE} (${ITERATIONS} samples per endpoint, local single-node stack):"
measure "GET /actuator/health/readiness" "/actuator/health/readiness" public
if [ -n "$PASSWORD" ]; then
  measure "GET /api/v1/dashboard/summary" "/api/v1/dashboard/summary" auth
  measure "GET /api/v1/videos" "/api/v1/videos" auth
  measure "GET /api/v1/billing/transactions?size=50" "/api/v1/billing/transactions?size=50" auth
  measure "GET /api/v1/media?size=20" "/api/v1/media?size=20" auth
else
  echo "(authenticated endpoints skipped: no YIPPILO_BOOTSTRAP_ADMIN_PASSWORD in .env)"
fi
echo "Record these numbers as the baseline; they are measurements, not an SLO."
