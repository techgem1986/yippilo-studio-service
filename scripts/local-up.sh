#!/usr/bin/env bash
# Starts the local stack with health-checked dependencies and waits for API readiness.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

if ! docker info >/dev/null 2>&1; then
  echo "Docker daemon is not available. Start Docker Desktop/Engine and retry." >&2
  exit 1
fi

if [ ! -f .env ]; then
  cp .env.example .env
  echo "Created .env from .env.example"
fi

# Generate the local encryption master key on first start if it is missing. The key is written only
# to the untracked .env file.
if ! grep -qE '^APP_ENCRYPTION_KEY=.+' .env; then
  if ! command -v openssl >/dev/null 2>&1; then
    echo "openssl is required to generate APP_ENCRYPTION_KEY" >&2
    exit 1
  fi
  key="$(openssl rand -base64 32)"
  tmp="$(mktemp)"
  awk -v key="$key" 'BEGIN{FS=OFS="="} /^APP_ENCRYPTION_KEY=/{print "APP_ENCRYPTION_KEY=" key; next} {print}' .env > "$tmp"
  mv "$tmp" .env
  echo "Generated APP_ENCRYPTION_KEY in .env (keep this file and back up the key)"
fi

# Local admin bootstrap defaults: a local-only password is generated if none was chosen.
if ! grep -qE '^YIPPILO_BOOTSTRAP_ADMIN_PASSWORD=.+' .env; then
  if ! command -v openssl >/dev/null 2>&1; then
    echo "openssl is required to generate the local admin password" >&2
    exit 1
  fi
  password="$(openssl rand -base64 18 | tr -d '/+=' | cut -c1-20)"
  tmp="$(mktemp)"
  awk -v pw="$password" 'BEGIN{FS=OFS="="} /^YIPPILO_BOOTSTRAP_ADMIN_PASSWORD=/{print "YIPPILO_BOOTSTRAP_ADMIN_PASSWORD=" pw; next} {print}' .env > "$tmp"
  mv "$tmp" .env
  echo "Generated local admin password in .env (YIPPILO_BOOTSTRAP_ADMIN_PASSWORD)"
fi

docker compose -f compose.yaml up --build -d

api_port="$(grep -E '^API_PORT=' .env | cut -d= -f2 || true)"
api_port="${api_port:-8080}"
echo "Waiting for API readiness on http://localhost:${api_port}/actuator/health/readiness ..."
for attempt in $(seq 1 90); do
  if curl -fsS "http://localhost:${api_port}/actuator/health/readiness" >/dev/null 2>&1; then
    echo "Yippilo Studio is ready:"
    echo "  UI:        http://localhost:${FRONTEND_PORT:-3000}"
    echo "  API:       http://localhost:${api_port}"
    echo "  Swagger:   http://localhost:${api_port}/swagger-ui.html"
    echo "  RabbitMQ:  http://localhost:${RABBITMQ_MANAGEMENT_PORT:-15672}"
    exit 0
  fi
  sleep 2
done

echo "API did not become ready in time. Recent logs:" >&2
docker compose -f compose.yaml logs --tail=80 api >&2 || true
exit 1
