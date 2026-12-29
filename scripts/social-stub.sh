#!/usr/bin/env bash
# Local social-connect stub: starts the deterministic Google OAuth/YouTube stub and points the
# stack at it, so "Connect YouTube" can be clicked end-to-end without a Google Cloud project.
#   scripts/social-stub.sh start   # start stub + configure stack + restart api/worker
#   scripts/social-stub.sh stop    # stop stub + remove the stub variables from .env
#   scripts/social-stub.sh status
# The stub is for local development only: it auto-consents and returns fixed tokens.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

STUB_JS="$ROOT_DIR/../yippilo-studio-ui/e2e/support/provider-stub.mjs"
STUB_PORT="${PROVIDER_STUB_PORT:-9999}"
STUB_PID_FILE="/tmp/yippilo-social-stub.pid"
STUB_LOG="/tmp/yippilo-social-stub.log"
BLOCK_BEGIN="# >>> social-stub (scripts/social-stub.sh)"
BLOCK_END="# <<< social-stub"

write_block() {
  local tmp
  tmp="$(mktemp)"
  # Drop any previous block, then append the current one.
  awk -v b="$BLOCK_BEGIN" -v e="$BLOCK_END" '
    $0 == b { skip = 1; next }
    $0 == e { skip = 0; next }
    !skip { print }
  ' .env > "$tmp"
  cat >> "$tmp" <<EOF

$BLOCK_BEGIN
# Local OAuth/API stub endpoints only: the client ID/secret are intentionally left to the Connect
# dialog so the in-app "paste the client secret" flow is what runs (any value works here).
YIPPILO_SOCIAL_GOOGLE_AUTH_BASE_URL=http://127.0.0.1:${STUB_PORT}/google-auth
YIPPILO_SOCIAL_GOOGLE_TOKEN_BASE_URL=http://host.docker.internal:${STUB_PORT}/google-token
YIPPILO_SOCIAL_GOOGLE_API_BASE_URL=http://host.docker.internal:${STUB_PORT}/google-api
$BLOCK_END
EOF
  mv "$tmp" .env
}

remove_block() {
  local tmp
  tmp="$(mktemp)"
  awk -v b="$BLOCK_BEGIN" -v e="$BLOCK_END" '
    $0 == b { skip = 1; next }
    $0 == e { skip = 0; next }
    !skip { print }
  ' .env > "$tmp"
  mv "$tmp" .env
}

start_stub() {
  if [ -f "$STUB_PID_FILE" ] && kill -0 "$(cat "$STUB_PID_FILE")" 2>/dev/null; then
    echo "Social stub already running (pid $(cat "$STUB_PID_FILE"))."
    return
  fi
  if ! command -v node >/dev/null 2>&1; then
    echo "node is required to run the local social stub." >&2
    exit 1
  fi
  PROVIDER_STUB_HOST=0.0.0.0 PROVIDER_STUB_PORT="$STUB_PORT" \
    nohup node "$STUB_JS" >"$STUB_LOG" 2>&1 &
  echo $! > "$STUB_PID_FILE"
  for _ in $(seq 1 20); do
    if curl -fsS "http://127.0.0.1:${STUB_PORT}/google-auth/o/oauth2/v2/auth?state=ping" >/dev/null 2>&1; then
      break
    fi
    sleep 0.5
  done
  echo "Social stub listening on http://127.0.0.1:${STUB_PORT} (log: $STUB_LOG)"
}

case "${1:-start}" in
  start)
    if [ ! -f .env ]; then
      cp .env.example .env
      echo "Created .env from .env.example"
    fi
    start_stub
    write_block
    docker compose up -d api worker >/dev/null
    echo "Waiting for API readiness ..."
    for _ in $(seq 1 60); do
      if curl -fsS "http://localhost:${API_PORT:-8080}/actuator/health/readiness" >/dev/null 2>&1; then
        echo "Ready. In the UI open Social accounts → Connect YouTube → Continue with Google."
        echo "The stub auto-consents and links a demo channel. Undo with: scripts/social-stub.sh stop"
        exit 0
      fi
      sleep 2
    done
    echo "API did not become ready; check 'docker compose logs api --tail 100'." >&2
    exit 1
    ;;
  stop)
    if [ -f "$STUB_PID_FILE" ]; then
      kill "$(cat "$STUB_PID_FILE")" 2>/dev/null || true
      rm -f "$STUB_PID_FILE"
    fi
    if [ -f .env ]; then
      remove_block
    fi
    # Remove any account created through the stub so demo data cannot be mistaken for a real one.
    docker compose exec -T postgres psql -U "${POSTGRES_USER:-yippilo}" -d "${POSTGRES_DB:-yippilo}" \
      -c "delete from social_accounts where platform = 'YOUTUBE' and external_account_id = 'UC-e2e-123';" \
      >/dev/null 2>&1 || true
    echo "Social stub stopped, removed from .env and stub-connected demo accounts deleted."
    echo "Restart the API to use real Google credentials: docker compose up -d api worker"
    ;;
  status)
    if [ -f "$STUB_PID_FILE" ] && kill -0 "$(cat "$STUB_PID_FILE")" 2>/dev/null; then
      echo "stub: running (pid $(cat "$STUB_PID_FILE"), port ${STUB_PORT})"
    else
      echo "stub: stopped"
    fi
    grep -q "$BLOCK_BEGIN" .env 2>/dev/null && echo "env: stub block present in .env" || echo "env: no stub block"
    ;;
  *)
    echo "Usage: scripts/social-stub.sh [start|stop|status]" >&2
    exit 2
    ;;
esac
