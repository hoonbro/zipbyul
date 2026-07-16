#!/usr/bin/env bash
set -euo pipefail

if [[ ! -f .env ]]; then
  echo ".env가 필요합니다." >&2
  exit 1
fi

export DEBUG_POSTGRES_PORT=${DEBUG_POSTGRES_PORT:-15434}
compose=(docker compose -p zipbyul-perf -f docker-compose.yml -f docker-compose.debug.yml)
cleanup() {
  "${compose[@]}" down -v --remove-orphans
}
trap cleanup EXIT

"${compose[@]}" up -d postgres flyway
"${compose[@]}" wait flyway

"${compose[@]}" exec -T postgres sh -c \
  'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<'SQL'
INSERT INTO anonymous_users(anonymous_id)
VALUES ('00000000-0000-0000-0000-000000000009');

INSERT INTO notification_inbox(anonymous_id, dedup_key, title, body, created_at)
SELECT '00000000-0000-0000-0000-000000000009',
       'perf-' || n, '성능 회귀', '알림함 인덱스 회귀', now() - (n || ' seconds')::interval
FROM generate_series(1, 100000) AS n;

INSERT INTO housing_complex(
    gu_name, complex_norm, display_name, transaction_count, source_count,
    last_contract_date, latest_sale_price_manwon
)
SELECT CASE WHEN n % 25 = 0 THEN '강남구' ELSE '성능구' || (n % 25) END,
       CASE WHEN n % 1000 = 0 THEN '래미안' || n ELSE '테스트단지' || n END,
       CASE WHEN n % 1000 = 0 THEN '래미안 ' || n ELSE '테스트 단지 ' || n END,
       1 + n % 500, 1, current_date - (n % 365), 50000 + n % 200000
FROM generate_series(1, 1000000) AS n;

ANALYZE notification_inbox;
ANALYZE housing_complex;
SQL

"${compose[@]}" exec -T postgres sh -c \
  'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
  < db/diagnostics/senior_review_benchmark.sql

echo "Performance regression passed: inbox 100k rows, complex registry 1M rows"
