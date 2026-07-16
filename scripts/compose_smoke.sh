#!/usr/bin/env bash
set -euo pipefail

if [[ ! -f .env ]]; then
  echo ".env가 필요합니다. CI에서는 .env.example을 복사해 사용합니다." >&2
  exit 1
fi

export WEB_PORT=${WEB_PORT:-18081}
export DEBUG_API_PORT=${DEBUG_API_PORT:-18080}
export DEBUG_POSTGRES_PORT=${DEBUG_POSTGRES_PORT:-15432}
compose=(docker compose -p zipbyul-smoke -f docker-compose.yml -f docker-compose.debug.yml)
cleanup() {
  "${compose[@]}" down -v --remove-orphans
}
trap cleanup EXIT

# Collector는 실제 공공 API를 호출하므로 smoke에서는 기동하지 않는다.
"${compose[@]}" up -d --build postgres flyway api web

for _ in {1..60}; do
  if curl -fs "http://127.0.0.1:${WEB_PORT}/" >/dev/null \
      && curl -fs "http://127.0.0.1:${DEBUG_API_PORT}/actuator/health" >/dev/null; then
    break
  fi
  sleep 2
done

curl -fsS "http://127.0.0.1:${WEB_PORT}/" >/dev/null
curl -fsS "http://127.0.0.1:${DEBUG_API_PORT}/actuator/health" >/dev/null

anonymous_json=$(curl -fsS -X POST "http://127.0.0.1:${WEB_PORT}/v1/anonymous-users")
anonymous_id=$(python3 -c 'import json,sys; print(json.load(sys.stdin)["anonymousId"])' <<<"${anonymous_json}")

curl -fsS -H "X-Anonymous-Id: ${anonymous_id}" \
  "http://127.0.0.1:${WEB_PORT}/v1/preferences" >/dev/null
curl -fsS --get \
  --data-urlencode 'gu=강남구' \
  --data-urlencode 'q=래미안' \
  "http://127.0.0.1:${WEB_PORT}/v1/complexes" >/dev/null

internal_status=$(curl -sS -o /dev/null -w '%{http_code}' \
  "http://127.0.0.1:${DEBUG_API_PORT}/internal/source-health")
if [[ "${internal_status}" != "403" ]]; then
  echo "internal endpoint fail-closed 검증 실패: ${internal_status}" >&2
  exit 1
fi

"${compose[@]}" exec -T postgres sh -c \
  'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
  < db/diagnostics/senior_review_benchmark.sql

"${compose[@]}" exec -T postgres sh -c \
  'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
  < db/diagnostics/data_quality_gate.sql

echo "Compose smoke passed: web, API health, anonymous preferences, complex search, internal 403, data quality"
