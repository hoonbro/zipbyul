#!/usr/bin/env bash
set -euo pipefail

apply=false
if [[ "${1:-}" == "--apply" ]]; then
  apply=true
elif [[ $# -gt 0 ]]; then
  echo "사용법: $0 [--apply]" >&2
  exit 64
fi

root_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
sql_file="${root_dir}/db/diagnostics/legacy_margin_notification_cutover.sql"

if [[ -n "${DATABASE_URL:-}" ]]; then
  psql "${DATABASE_URL}" -X -v apply="${apply}" -f "${sql_file}"
  exit 0
fi

compose=(docker compose -f "${root_dir}/docker-compose.yml" -f "${root_dir}/docker-compose.debug.yml")
"${compose[@]}" exec -T postgres sh -c \
  'psql -X -v ON_ERROR_STOP=1 -v apply="$1" -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
  sh "${apply}" < "${sql_file}"
