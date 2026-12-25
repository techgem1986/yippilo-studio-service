#!/usr/bin/env bash
# Canonical local test entry point: backend reactor tests, frontend typecheck/unit tests, optional
# integration tests (Docker required) and browser tests.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

if [ -z "${JAVA_HOME:-}" ] && command -v /usr/libexec/java_home >/dev/null 2>&1; then
  export JAVA_HOME="$(/usr/libexec/java_home -v 25)"
fi

echo "== Backend: unit, architecture and slice tests (./mvnw verify) =="
./mvnw -B verify

if [ "${1:-}" = "--integration" ]; then
  echo "== Backend: integration tests against Testcontainers (./mvnw -Pintegration verify) =="
  ./mvnw -B -Pintegration verify
fi

echo "== Frontend: typecheck, lint and unit tests =="
pnpm --dir ../yippilo-studio-ui typecheck
pnpm --dir ../yippilo-studio-ui test

if [ "${1:-}" = "--e2e" ]; then
  echo "== Frontend: Playwright browser tests =="
  pnpm --dir ../yippilo-studio-ui test:e2e
fi

echo "All requested checks passed."
