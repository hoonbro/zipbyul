\set ON_ERROR_STOP on
\set gu_name '강남구'
\set search_term '래미안'
\timing on

BEGIN TRANSACTION READ ONLY;
SET LOCAL TIME ZONE 'Asia/Seoul';

SELECT now() AS measured_at,
       current_setting('server_version') AS postgres_version,
       current_setting('TimeZone') AS database_timezone;

SELECT pg_size_pretty(pg_database_size(current_database())) AS database_size,
       (SELECT version
        FROM flyway_schema_history
        WHERE success
        ORDER BY installed_rank DESC
        LIMIT 1) AS flyway_version;

SELECT name, setting, unit
FROM pg_settings
WHERE name IN (
    'effective_cache_size',
    'max_connections',
    'shared_buffers',
    'work_mem'
)
ORDER BY name;

SELECT relname AS table_name,
       n_live_tup AS estimated_rows,
       pg_size_pretty(pg_relation_size(relid)) AS table_size,
       pg_size_pretty(pg_indexes_size(relid)) AS index_size,
       pg_size_pretty(pg_total_relation_size(relid)) AS total_size
FROM pg_stat_user_tables
ORDER BY pg_total_relation_size(relid) DESC, relname;

SELECT status,
       count(*) AS event_count,
       min(created_at) AS oldest_created_at,
       min(claimed_at) FILTER (WHERE status = 'CLAIMED') AS oldest_claimed_at
FROM domain_event
GROUP BY status
ORDER BY status;

SELECT count(*) FILTER (
           WHERE status = 'NEW' AND scheduled_at <= now()
       ) AS due_new_count,
       min(scheduled_at) FILTER (
           WHERE status = 'NEW' AND scheduled_at <= now()
       ) AS oldest_due_at,
       now() - min(scheduled_at) FILTER (
           WHERE status = 'NEW' AND scheduled_at <= now()
       ) AS oldest_due_age,
       max(retry_count) FILTER (WHERE status = 'FAILED') AS max_failed_retry
FROM domain_event;

SELECT status, count(*) AS notification_count
FROM notification_logs
GROUP BY status
ORDER BY status;

SELECT min(available_at) FILTER (WHERE status = 'PENDING') AS oldest_pending_at,
       now() - min(available_at) FILTER (WHERE status = 'PENDING') AS oldest_pending_age,
       min(claimed_at) FILTER (WHERE status = 'CLAIMED') AS oldest_claimed_at,
       count(*) FILTER (
           WHERE status = 'CLAIMED'
             AND claimed_at < now() - interval '5 minutes'
       ) AS stale_claimed_count
FROM notification_logs;

SELECT channel,
       count(*) AS pending_count,
       count(*) FILTER (WHERE available_at <= now()) AS due_count,
       count(*) FILTER (WHERE available_at > now()) AS future_count,
       count(DISTINCT anonymous_id) AS user_count
FROM notification_logs
WHERE status = 'PENDING'
GROUP BY channel
ORDER BY pending_count DESC;

WITH per_user AS (
    SELECT anonymous_id, count(*) AS notification_count
    FROM notification_logs
    GROUP BY anonymous_id
)
SELECT count(*) AS users_with_notifications,
       percentile_cont(0.50) WITHIN GROUP (ORDER BY notification_count) AS p50_per_user,
       percentile_cont(0.95) WITHIN GROUP (ORDER BY notification_count) AS p95_per_user,
       max(notification_count) AS max_per_user
FROM per_user;

SELECT source_code,
       status,
       count(*) AS run_count,
       sum(fetched_count) AS fetched_count,
       sum(new_count) AS new_count,
       sum(duplicate_count) AS duplicate_count
FROM collect_job_log
WHERE started_at >= now() - interval '7 days'
GROUP BY source_code, status
ORDER BY source_code, status;

SELECT source_code,
       last_success_at,
       last_failure_at,
       consecutive_failure_count,
       display_available
FROM source_health_status
ORDER BY source_code;

EXPLAIN (ANALYZE, BUFFERS, WAL, SETTINGS)
SELECT id, complex_norm, display_name, gu_name, transaction_count, last_contract_date
FROM housing_complex
WHERE gu_name = :'gu_name'
  AND (display_name ILIKE '%' || :'search_term' || '%'
       OR complex_norm ILIKE '%' || :'search_term' || '%')
ORDER BY CASE WHEN display_name ILIKE :'search_term' || '%' THEN 0 ELSE 1 END,
         GREATEST(similarity(display_name, :'search_term'),
                  similarity(complex_norm, :'search_term')) DESC,
         transaction_count DESC, last_contract_date DESC NULLS LAST
LIMIT 20;

COMMIT;
