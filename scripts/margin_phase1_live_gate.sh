#!/usr/bin/env bash
set -euo pipefail

strict=false
if [[ "${1:-}" == "--strict-rone" ]]; then
  strict=true
elif [[ $# -gt 0 ]]; then
  echo "사용법: $0 [--strict-rone]" >&2
  exit 64
fi

root_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
sql_file="${root_dir}/db/diagnostics/margin_phase1_live_gate.sql"

if [[ -n "${DATABASE_URL:-}" ]]; then
  psql "${DATABASE_URL}" -X -v strict_rone="${strict}" -f "${sql_file}"
  exit 0
fi

docker compose -f "${root_dir}/docker-compose.yml" exec -T postgres sh -c \
  'psql -X -v ON_ERROR_STOP=1 -v strict_rone="$1" -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
  sh "${strict}" < "${sql_file}"
